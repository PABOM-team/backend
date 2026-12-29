package lab;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name="lab.probe", havingValue="true")
public class Probe {
    private final JdbcTemplate db;
    private final io.micrometer.core.instrument.MeterRegistry metrics;
    private final TransactionTemplate tx;
    private final List<Long> ticks = new CopyOnWriteArrayList<>();

    Probe(JdbcTemplate db, TransactionTemplate tx, io.micrometer.core.instrument.MeterRegistry metrics) {
        this.metrics = metrics;
        this.db = db;
        this.tx = tx;
    }

    @Configuration(proxyBeanMethods=false)
    @ConditionalOnProperty(name="lab.scheduling", havingValue="true")
    @EnableScheduling
    static class Scheduling {}

    @Scheduled(fixedDelay=100)
    void tick() {
        ticks.add(System.nanoTime());
    }

    @PostMapping("/batch")
    void batch() {
        ticks.clear();
        tx.executeWithoutResult(status -> {
            for (int i=0; i<50; i++) {
                db.update("""
                        INSERT INTO pending_uploads(storage_key, created_at, due_at)
                        VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                        """, "files/probe/"+i);
            }
        });
    }

    @PostMapping("/ticks")
    Map<String,Object> ticks() {
        return Map.of("ticks", ticks, "remaining", db.queryForObject(
                "SELECT COUNT(*) FROM pending_uploads WHERE recheck = FALSE", Integer.class));
    }

    @PostMapping("/lock")
    long lock(@RequestParam long id) {
        long start = System.nanoTime();
        tx.executeWithoutResult(status -> db.queryForList("SELECT id FROM files WHERE id=? FOR UPDATE", id));
        return TimeUnit.NANOSECONDS.toMicros(System.nanoTime()-start);
    }

    @PostMapping("/query-cost")
    List<Map<String,Object>> queryCost() {
        db.execute("CREATE TABLE lab_files LIKE files");
        boolean sharedCreated = false;
        try {
            // 적용 후에도 비교용 복제 테이블은 인덱스 없는 기준선에서 시작한다.
            if (db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.statistics
                    WHERE table_schema = DATABASE() AND table_name = 'lab_files'
                    AND index_name = 'idx_files_physical_storage_key'
                    """, Integer.class) > 0) {
                db.execute("ALTER TABLE lab_files DROP INDEX idx_files_physical_storage_key");
            }
            db.execute("CREATE TABLE lab_shared LIKE shared_photo_objects");
            sharedCreated = true;
            db.execute("""
                    INSERT INTO lab_shared(id,storage_key)
                    WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<100)
                    SELECT (a.i-1)*100+b.i, CONCAT('files/shared/',(a.i-1)*100+b.i)
                    FROM n a CROSS JOIN n b
                    """);
            db.execute("""
                    INSERT INTO lab_files(owner_id,purpose,content_type,size_bytes,width,height,storage_key,
                                          status,temp_expires_at,created_at,shared_object_id,physical_storage_key)
                    WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<1000)
                    SELECT 1,'PET_PHOTO','image/png',1,1,1,CONCAT('files/1/pet_photo/',a.i,'/',b.i),
                           'TEMP',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,s.id,s.storage_key
                    FROM n a JOIN n b ON b.i<=100
                    LEFT JOIN lab_shared s ON s.id=(a.i-1)*100+b.i
                    """);
            db.execute("ANALYZE TABLE lab_files");
            var results = new ArrayList<Map<String,Object>>();
            for (boolean indexed : List.of(false,true)) {
                if (indexed) db.execute("CREATE INDEX idx_lab_physical ON lab_files(physical_storage_key)");
                for (boolean split : List.of(false,true)) {
                    for (String key : List.of("files/missing","files/1/pet_photo/500/1","files/shared/9999")) {
                        results.add(measure(indexed,split,key));
                    }
                }
            }
            return results;
        } finally {
            db.execute("DROP TABLE IF EXISTS lab_files");
            if (sharedCreated) db.execute("DROP TABLE lab_shared");
        }
    }

    private Map<String,Object> measure(boolean indexed, boolean split, String key) {
        String original = "SELECT COUNT(*) FROM lab_files WHERE storage_key=? OR physical_storage_key=?";
        String logical = "SELECT EXISTS(SELECT 1 FROM lab_files WHERE storage_key=?)";
        String physical = "SELECT EXISTS(SELECT 1 FROM lab_files WHERE physical_storage_key=?)";
        var plans = new ArrayList<String>();
        if (split) {
            plans.addAll(db.queryForList("EXPLAIN ANALYZE "+logical,String.class,key));
            plans.addAll(db.queryForList("EXPLAIN ANALYZE "+physical,String.class,key));
        } else {
            plans.addAll(db.queryForList("EXPLAIN ANALYZE "+original,String.class,key,key));
        }
        var samples = new ArrayList<Long>();
        var timer = metrics.get("hikaricp.connections.usage").timer();
        double before = 0;
        long count = 0;
        for (int i=0; i<21; i++) {
            long started = System.nanoTime();
            boolean found = tx.execute(status -> split
                    ? db.queryForObject(logical,Boolean.class,key) || db.queryForObject(physical,Boolean.class,key)
                    : db.queryForObject(original,Long.class,key,key)>0);
            if (found == key.equals("files/missing")) throw new IllegalStateException("invalid lookup");
            if (i>0) samples.add(System.nanoTime()-started);
            else {
                before = timer.totalTime(TimeUnit.MILLISECONDS);
                count = timer.count();
            }
        }
        return Map.of("indexed",indexed,"split",split,"key",key,"plans",plans,"ns",samples,
                "connection_ms",timer.totalTime(TimeUnit.MILLISECONDS)-before,"connections",timer.count()-count);
    }
}
