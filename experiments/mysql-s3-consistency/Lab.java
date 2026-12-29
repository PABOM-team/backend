package lab;

import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.file.application.command.UploadFileCommand;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.application.service.*;
import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.infrastructure.persistence.*;
import com.pabom.backend.file.infrastructure.scheduling.FileCleanupScheduler;
import com.pabom.backend.file.infrastructure.storage.S3FileStorageAdapter;
import com.pabom.backend.global.storage.S3Properties;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.type.*;
import com.pabom.backend.pet.infrastructure.persistence.PetJpaRepository;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.infrastructure.persistence.*;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.security.servlet.ManagementWebSecurityAutoConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.*;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods=false)
@EnableAutoConfiguration(exclude={SecurityAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class,
        ManagementWebSecurityAutoConfiguration.class})
@EntityScan("com.pabom.backend")
@EnableJpaRepositories(basePackages={"com.pabom.backend.file.infrastructure.persistence",
        "com.pabom.backend.user.infrastructure.persistence","com.pabom.backend.pet.infrastructure.persistence",
        "com.pabom.backend.record.infrastructure.persistence"})
@Import({FilePersistenceAdapter.class, UserPersistenceAdapter.class, FileUploadService.class,
        PhotoUsageService.class, SharedPhotoService.class, FileCleanupService.class, FileCleanupScheduler.class,
        Lab.Api.class, Lab.Production.class, Probe.class})
public class Lab {
    static final String BUCKET = "pabom-lab";
    static final String MODE = System.getProperty("lab.mode");
    static final URI ENDPOINT = URI.create("http://127.0.0.1:" + Integer.parseInt(System.getProperty("lab.proxy")));
    static final StaticCredentialsProvider KEYS = StaticCredentialsProvider.create(AwsBasicCredentials.create("test","test"));
    static final byte[] PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=");
    static final ThreadLocal<String> fault = new ThreadLocal<>();
    static volatile boolean failDelete;
    static volatile CountDownLatch pause = new CountDownLatch(1);
    static volatile boolean paused;
    static final ReentrantReadWriteLock gate = new ReentrantReadWriteLock(true);

    public static void main(String[] args) {
        int port = Integer.parseInt(System.getProperty("lab.mysql"));
        String url = "jdbc:mysql://127.0.0.1:" + port + "/pabom_lab" + (MODE.equals("D") ? "_d" : "") + "?connectTimeout=3000&socketTimeout=12000&allowPublicKeyRetrieval=true&useSSL=false";
        var context = SpringApplication.run(Lab.class, "--spring.config.location=optional:classpath:/lab-only.yml",
                "--server.address=127.0.0.1", "--server.port=0", "--server.tomcat.threads.max=48",
                "--spring.datasource.url="+url, "--spring.datasource.username=lab", "--spring.datasource.password=lab",
                "--spring.datasource.hikari.maximum-pool-size=4", "--spring.datasource.hikari.connection-timeout=2500",
                "--spring.jpa.open-in-view=false","--spring.jpa.hibernate.ddl-auto=validate",
                "--server.tomcat.mbeanregistry.enabled=true","--springdoc.api-docs.enabled=false",
                "--app.files.cleanup-interval-ms="+(Boolean.getBoolean("lab.scheduling") ? 1000 : 300000),
                "--app.files.cleanup-retry-delay-ms=100","--spring.main.banner-mode=off");
        System.out.println("LAB_PORT " + context.getEnvironment().getProperty("local.server.port"));
    }

    static final java.util.concurrent.atomic.AtomicLong offset = new java.util.concurrent.atomic.AtomicLong();

    static class Production implements ImportSelector {
        public String[] selectImports(org.springframework.core.type.AnnotationMetadata metadata) {
            return MODE.equals("D")
                    ? new String[]{"com.pabom.backend.file.application.service.UploadRecoveryService"}
                    : new String[0];
        }
    }

    @Bean Clock clock() {
        return new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return Clock.offset(Clock.system(zone), Duration.ofSeconds(offset.get())); }
            public Instant instant() { return Instant.now().plusSeconds(offset.get()); }
        };
    }

    @Bean S3Client client() {
        return clientWithAttempts(Integer.getInteger("lab.attempts", MODE.equals("D") ? 4 : 2));
    }

    @Bean(defaultCandidate=false)
    S3Client uploadS3Client() {
        return clientWithAttempts(2);
    }

    S3Client clientWithAttempts(int attempts) {
        return S3Client.builder().endpointOverride(ENDPOINT).credentialsProvider(KEYS).region(Region.US_EAST_1)
                .forcePathStyle(true).overrideConfiguration(c -> c.retryStrategy(b -> b.maxAttempts(attempts))
                        .apiCallTimeout(Duration.ofSeconds(5)).apiCallAttemptTimeout(Duration.ofSeconds(2))).build();
    }

    @Bean S3Presigner signer() {
        return S3Presigner.builder().endpointOverride(ENDPOINT).credentialsProvider(KEYS).region(Region.US_EAST_1)
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build()).build();
    }

    @Bean S3Properties properties() {
        return new S3Properties("us-east-1", BUCKET, 600);
    }

    @Bean FileStoragePort storage(org.springframework.beans.factory.config.AutowireCapableBeanFactory factory,
            MeterRegistry metrics) {
        var adapter = factory.createBean(S3FileStorageAdapter.class);
        return new FileStoragePort() {
            public void upload(String key, String type, byte[] content) {
                if (MODE.equals("D") && TransactionSynchronizationManager.isActualTransactionActive())
                    throw new IllegalStateException("PUT in transaction");
                if ("reserved".equals(fault.get())) Runtime.getRuntime().halt(73);
                adapter.upload(key, type, content);
                if ("kill".equals(fault.get())) Runtime.getRuntime().halt(73);
                if ("pause".equals(fault.get())) {
                    paused = true;
                    try {
                        if (!pause.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("pause expired");
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ex);
                    } finally { paused = false; }
                }
            }
            public String createDownloadUrl(String key, Duration ttl) {
                if ("rollback".equals(fault.get())) throw new IllegalStateException("injected rollback");
                return adapter.createDownloadUrl(key, ttl);
            }
            public void delete(String key) {
                if (failDelete) throw new IllegalStateException("injected delete failure");
                if (TransactionSynchronizationManager.isSynchronizationActive()
                        && TransactionSynchronizationManager.isActualTransactionActive()) {
                    long started = System.nanoTime();
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        public void afterCompletion(int status) {
                            metrics.timer("lab.delete.lock").record(System.nanoTime()-started, TimeUnit.NANOSECONDS);
                        }
                    });
                }
                adapter.delete(key);
                if ("dbfail".equals(fault.get())) throw new IllegalStateException("injected DB rollback");
            }
        };
    }

    @RestController
    static class Api {
        final JdbcTemplate db;
        final TransactionTemplate tx;
        final FileUploadService uploads;
        final FileCleanupService cleanup;
        final FileCleanupScheduler scheduler;
        final FileStoragePort storage;
        final PhotoUsageService usage;
        final SharedPhotoService shared;
        final UserJpaRepository users;
        final PetJpaRepository pets;
        final FileJpaRepository files;
        final MeterRegistry metrics;
        final S3Client s3;
        final Map<TransactionExecution,Long> started = new ConcurrentHashMap<>();

        Api(JdbcTemplate db, PlatformTransactionManager manager, FileUploadService uploads,
                FileCleanupService cleanup, FileCleanupScheduler scheduler, FileStoragePort storage,
                PhotoUsageService usage, SharedPhotoService shared, UserJpaRepository users,
                PetJpaRepository pets, FileJpaRepository files, MeterRegistry metrics, S3Client s3) {
            this.db=db;
            this.tx=new TransactionTemplate(manager);
            this.uploads=uploads;
            this.cleanup=cleanup;
            this.scheduler=scheduler;
            this.storage=storage;
            this.usage=usage;
            this.shared=shared;
            this.users=users;
            this.pets=pets;
            this.files=files;
            this.metrics=metrics;
            this.s3=s3;
            db.execute("create table if not exists lab_jobs (k varchar(500) primary key, owner bigint, payload blob, state varchar(20), file_id bigint)");
            ((AbstractPlatformTransactionManager)manager).addListener(new TransactionExecutionListener() {
                public void beforeBegin(TransactionExecution t) { started.put(t, System.nanoTime()); }
                public void afterCommit(TransactionExecution t, Throwable ex) { end(t); }
                public void afterRollback(TransactionExecution t, Throwable ex) { end(t); }
                private void end(TransactionExecution t) {
                    Long start = started.remove(t);
                    if (start != null) metrics.timer("lab.tx").record(System.nanoTime()-start, TimeUnit.NANOSECONDS);
                }
            });
        }

        @PostMapping("/reset")
        long reset() {
            failDelete=false;
            offset.set(0);
            if (MODE.equals("D")) db.update("delete from pending_uploads");
            paused=false;
            pause=new CountDownLatch(1);
            for (var key : objects()) storage.delete(key);
            for (String table : List.of("pets","lab_jobs","files","shared_photo_objects","users"))
                db.update("delete from "+table);
            return owner();
        }

        @PostMapping("/owner")
        long owner() {
            return users.saveAndFlush(User.pending(OAuthProvider.GOOGLE, UUID.randomUUID().toString(),
                    "lab", Instant.now())).getId();
        }

        @PostMapping("/upload")
        long upload(@RequestParam long owner, @RequestParam(defaultValue="none") String inject) {
            gate.readLock().lock();
            fault.set(inject);
            try {
                if (!MODE.equals("B")) {
                    long id = uploads.upload(new UploadFileCommand(owner, FilePurpose.PET_PHOTO, "image/png", PNG)).id();
                    if ("committed".equals(inject)) Runtime.getRuntime().halt(73);
                    return id;
                }
                String key = "files/"+owner+"/pet_photo/"+UUID.randomUUID()+".png";
                tx.executeWithoutResult(t -> {
                    validate(owner);
                    db.update("insert into lab_jobs values(?,?,?,'PENDING',null)",key,owner,PNG);
                });
                return replay(key);
            } finally {
                fault.remove();
                gate.readLock().unlock();
            }
        }

        void validate(long owner) {
            usage.lockOwner(owner);
            usage.validateUpload(owner, FilePurpose.PET_PHOTO, null);
        }

        long replay(String key) {
            var job = db.queryForMap("select * from lab_jobs where k=?",key);
            if ("DONE".equals(job.get("state"))) return ((Number)job.get("file_id")).longValue();
            long owner = ((Number)job.get("owner")).longValue();
            byte[] content = (byte[])job.get("payload");
            storage.upload(key,"image/png",content);
            try {
                return tx.execute(t -> {
                    validate(owner);
                    var file = files.save(File.temporary(owner,FilePurpose.PET_PHOTO,"image/png",content.length,1,1,key,Instant.now()));
                    storage.createDownloadUrl(key,FileUploadService.DOWNLOAD_URL_VALIDITY);
                    db.update("update lab_jobs set state='DONE',payload=null,file_id=? where k=?",file.getId(),key);
                    return file.getId();
                });
            } catch (RuntimeException failure) {
                // A commit with an unknown outcome must never trigger a blind compensation.
                if ("rollback".equals(fault.get())) {
                    db.update("update lab_jobs set state='CANCEL',payload=null where k=? and state='PENDING'",key);
                    try { cancel(key); } catch (RuntimeException ex) { failure.addSuppressed(ex); }
                }
                throw failure;
            }
        }

        void cancel(String key) {
            if (db.queryForObject("select count(*) from lab_jobs where k=? and state='CANCEL'",Integer.class,key)==1
                    && db.queryForObject("select count(*) from files where coalesce(physical_storage_key,storage_key)=?",Integer.class,key)==0) {
                storage.delete(key);
                db.update("delete from lab_jobs where k=? and state='CANCEL'",key);
            }
        }

        @PostMapping("/advance")
        void advance(@RequestParam long seconds) {
            if (!MODE.equals("D")) throw new IllegalStateException();
            offset.addAndGet(seconds);
        }

        @PostMapping("/recover")
        int recover() {
            if (MODE.equals("D")) {
                scheduler.recoverUploads();
                scheduler.cleanUpFiles();
                return 0;
            }
            if (!gate.writeLock().tryLock()) return -1;
            try {
                scheduler.cleanUpFiles();
                int count=0;
                if (MODE.equals("B")) {
                    for (String key : db.queryForList("select k from lab_jobs where state='CANCEL'",String.class)) {
                        cancel(key);
                        count++;
                    }
                    for (String key : db.queryForList("select k from lab_jobs where state='PENDING'",String.class)) {
                        replay(key);
                        count++;
                    }
                }
                if (MODE.equals("C")) {
                    Instant cutoff=Instant.now().minusSeconds(2);
                    var request=ListObjectsV2Request.builder().bucket(BUCKET).prefix("files/").maxKeys(2).build();
                    for (var page : s3.listObjectsV2Paginator(request)) {
                        for (var object : page.contents()) {
                            if (object.lastModified().isAfter(cutoff)) continue;
                            String key=object.key();
                            if (db.queryForObject("select count(*) from files where coalesce(physical_storage_key,storage_key)=?",Integer.class,key)==0
                                    && db.queryForObject("select count(*) from lab_jobs where k=? and state='PENDING'",Integer.class,key)==0) {
                                storage.delete(key);
                                count++;
                            }
                        }
                    }
                }
                return count;
            } finally { gate.writeLock().unlock(); }
        }

        @PostMapping("/release")
        void release(@RequestParam long id, @RequestParam(defaultValue="none") String inject) {
            failDelete=inject.equals("delete");
            fault.set(inject);
            try {
                tx.executeWithoutResult(t -> cleanup.registerReleasedFiles(List.of(id)));
                cleanup.processReleasedFiles(List.of(id));
            } finally {
                fault.remove();
                failDelete=false;
            }
        }

        @PostMapping("/fail")
        void fail(@RequestParam boolean enabled) { failDelete=enabled; }

        @PostMapping("/resume")
        void resume() { pause.countDown(); }

        @PostMapping("/share")
        long share(@RequestParam long id, @RequestParam long owner, @RequestParam long receiver) {
            return tx.execute(t -> shared.copy(id,owner,receiver,FilePurpose.PET_PHOTO,null,null,Instant.now()).getId());
        }

        @PostMapping("/attach")
        void attach(@RequestParam long id, @RequestParam long owner, @RequestParam(defaultValue="false") boolean hold) {
            tx.executeWithoutResult(t -> {
                usage.lockOwner(owner);
                usage.validateAttachment(owner,FilePurpose.PET_PHOTO,null,id);
                pets.saveAndFlush(Pet.create(owner,UUID.randomUUID().toString(),1L,"lab",List.of(),
                        null,null,null,null,Certainty.UNKNOWN,Sex.UNKNOWN,Certainty.UNKNOWN,id,Instant.now()));
                if (hold) {
                    paused=true;
                    try { pause.await(10,TimeUnit.SECONDS); }
                    catch (InterruptedException ex) { throw new IllegalStateException(ex); }
                    finally { paused=false; }
                }
            });
        }

        @GetMapping("/usage")
        long usage(@RequestParam long owner) { return usage.usage(owner).used(); }

        @GetMapping("/snapshot")
        Map<String,Object> snapshot() {
            return Map.of("objects",objects(),"files",db.queryForList("select id,coalesce(physical_storage_key,storage_key) as obj,status,cleanup_retry_at from files"),
                    "jobs",db.queryForList(MODE.equals("D")
                            ? "select storage_key as k, 'PENDING' as state, attempts, recheck, final_check from pending_uploads"
                            : "select k,state,file_id from lab_jobs"),
                    "pets",db.queryForList("select photo_file_id from pets"),
                    "paused",paused,"mysql",db.queryForObject("select version()",String.class));
        }

        List<String> objects() {
            return s3.listObjectsV2Paginator(b -> b.bucket(BUCKET)).contents().stream().map(S3Object::key).toList();
        }

        @PostMapping("/bucket")
        void bucket() {
            try {
                s3.createBucket(b -> b.bucket(BUCKET));
            } catch (BucketAlreadyOwnedByYouException alreadyOwned) {
                s3.headBucket(b -> b.bucket(BUCKET));
            }
        }

        @PostMapping("/replay")
        long repeat(@RequestParam long id) {
            gate.writeLock().lock();
            try {
                return replay(db.queryForObject("select k from lab_jobs where file_id=?",String.class,id));
            } finally { gate.writeLock().unlock(); }
        }

        @GetMapping("/writes")
        Map<String,Long> writes() {
            Map<String,Long> result = new HashMap<>();
            db.query("SHOW GLOBAL STATUS WHERE Variable_name IN ('Innodb_rows_inserted','Innodb_rows_updated','Innodb_rows_deleted')",
                    rs -> { result.put(rs.getString(1).toLowerCase(Locale.ROOT), rs.getLong(2)); });
            return result;
        }

        @GetMapping("/meters")
        Map<String,Number> meters() {
            var map=new HashMap<String,Number>();
            for (String name : List.of("hikaricp.connections.pending","hikaricp.connections.active",
                    "process.cpu.usage","jvm.memory.used","tomcat.threads.busy")) {
                var values=metrics.find(name).gauges();
                if (!values.isEmpty()) map.put(name,values.stream().mapToDouble(g -> g.value()).sum());
            }
            for (String name : List.of("hikaricp.connections.timeout", "pabom.upload.recovery.retries")) {
                var counter = metrics.find(name).counter();
                if (counter != null) map.put(name+".count", counter.count());
            }
            for (String name : List.of("hikaricp.connections.usage","lab.tx","lab.delete.lock")) {
                var timer=metrics.find(name).timer();
                if (timer!=null) {
                    map.put(name+".ms",timer.totalTime(TimeUnit.MILLISECONDS));
                    map.put(name+".count",timer.count());
                }
            }
            return map;
        }
    }
}
