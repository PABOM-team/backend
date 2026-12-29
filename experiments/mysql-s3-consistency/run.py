import argparse
import concurrent.futures as futures
import datetime
import http.client
import hashlib
import json
import os
from pathlib import Path
import platform
import queue
import signal
import subprocess
import sys
import threading
import time
import traceback
import urllib.parse
import uuid

import proxy
from report import report

ROOT = Path(__file__).resolve().parent
os.chdir(ROOT)


def now():
    return datetime.datetime.now(datetime.timezone.utc).isoformat()


def save(path, obj):
    path.write_text(json.dumps(obj, indent=2, ensure_ascii=False, allow_nan=False))


class Worker:
    def __init__(self, mode, db, relay, log):
        self.mode, self.db, self.relay, self.log = mode, db, relay, log
        self.process = None
        self.samples = []
        self.calls = []
        self.options = []
        self.after_final = False

    def start(self):
        classpath = '.classpath' if self.mode == 'D' else '.legacy/.classpath'
        cp = '.classes'+os.pathsep+Path(classpath).read_text()
        args = ['java', '-Xmx512m', '-XX:ActiveProcessorCount=2', '-Djava.awt.headless=true',
                *self.options, '-Dlab.mode='+self.mode, '-Dlab.mysql='+str(self.db),
                '-Dlab.proxy='+str(self.relay.server_port), '-cp', cp, 'lab.Lab']
        self.process = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                        text=True, env={'PATH': os.environ['PATH'], 'AWS_EC2_METADATA_DISABLED':'true'})
        ready = queue.Queue()

        def drain(process):
            for line in process.stdout:
                self.log.write(line)
                if line.startswith('LAB_PORT '):
                    ready.put(int(line.split()[1]))
            ready.put(None)

        threading.Thread(target=drain, args=(self.process,), daemon=True).start()
        self.port = ready.get(timeout=90)
        if not self.port or self.call('actuator/health')['status'] != 'UP':
            raise RuntimeError('Spring startup failed, see logs')

    def stop(self):
        if self.process and self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(8)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait(5)

    def restart(self):
        self.stop()
        self.start()

    def call(self, route, expected=200, **params):
        conn = http.client.HTTPConnection('127.0.0.1', self.port, timeout=22)
        start = time.monotonic()
        status = None
        try:
            method = 'GET' if route in ('snapshot','meters','writes','usage','actuator/health') else 'POST'
            conn.request(method, '/'+route+'?'+urllib.parse.urlencode(params))
            res = conn.getresponse()
            status, data = res.status, res.read()
            if status != expected and not (expected==0 and status in (200,500)):
                raise RuntimeError(f'{route}: HTTP {status} expected {expected}: {data[:160]}')
            return json.loads(data) if data else None
        finally:
            conn.close()
            if route in ('upload','usage','attach','release'):
                self.calls.append(dict(route=route, status=status, ms=(time.monotonic()-start)*1000,
                                       completed=time.monotonic()))

    def wait_pause(self):
        deadline = time.monotonic()+8
        while time.monotonic() < deadline:
            if self.call('snapshot')['paused']:
                return
            time.sleep(.05)
        raise TimeoutError('pause hook')

    def sample(self, done):
        while not done.is_set():
            try:
                self.samples.append(self.call('meters'))
            except OSError:
                return
            done.wait(.05)

    def run(self, sid, concurrency):
        call = self.call
        relay = self.relay
        owner = call('reset')
        other = call('owner')
        keep = call('upload', owner=other)
        call('attach', id=keep, owner=other)
        if sid == 'S18':
            source = call('upload',owner=owner)
            copy = call('share',id=source,owner=owner,receiver=other)
            call('release',id=source)
        if sid in ('S11','S17'):
            # Exercise a second LIST page with legitimate temporary files.
            for _ in range(2):
                call('upload',owner=other)
        before = call('snapshot')
        self.calls, self.samples = [], []
        relay.events = []
        meters = call('meters')
        writes_before = call('writes')
        done = threading.Event()
        sampler = threading.Thread(target=self.sample, args=(done,), daemon=True)
        sampler.start()
        start = time.monotonic()
        fault = sid in ('S01','S02','S03','S04','S05','S06','S07','S12','S13','S14','S15','S16','S17','S18')
        target = None
        expected_live = len(before['files'])
        retry_calls = 0
        observed = None
        recovery_ms = None
        late = None
        try:
            if sid in ('S01','S02'):
                call('fail', enabled=str(sid=='S02').lower())
                call('upload', expected=500, owner=owner, inject='rollback')
                call('fail', enabled='false')
            elif sid in ('S03','S13','S14'):
                hook = {'S03':'kill','S13':'reserved','S14':'committed'}[sid]
                try:
                    call('upload', owner=owner, inject=hook)
                except http.client.RemoteDisconnected:
                    if self.process.wait(8) != 73:
                        raise RuntimeError('halt hook failed')
                    observed = time.monotonic()
                else:
                    raise RuntimeError('missing halt')
                self.start()
                if sid == 'S14':
                    expected_live += 1
            elif sid in ('S04','S05','S07'):
                target = call('upload', owner=owner)
                call('release', id=target, inject='dbfail' if sid=='S05' else 'delete')
            elif sid == 'S06':
                relay.fault = 'lost'
                call('upload', owner=owner, expected=500)
                relay.fault = 'pass'
                if not any(e.get('status')==200 and e['action']=='lost' for e in relay.events):
                    raise RuntimeError('PUT was not confirmed upstream')
            elif sid in ('S15','S16','S18'):
                if sid in ('S16','S18'):
                    relay.release.clear()
                    relay.fault = 'late'
                else:
                    relay.fault = 'lost'
                call('upload', owner=owner, expected=500)
                relay.fault = 'pass'
            elif sid in ('S08','S11','S17'):
                with futures.ThreadPoolExecutor(2) as pool:
                    if sid == 'S08':
                        target = call('upload', owner=owner)
                        pending = pool.submit(call,'attach',id=target,owner=owner,hold='true')
                    else:
                        pending = pool.submit(call,'upload',owner=owner,inject='pause',expected=500 if sid=='S17' else 200)
                    self.wait_pause()
                    try:
                        if sid == 'S08':
                            release = pool.submit(call,'release',id=target)
                            time.sleep(.2)
                            if release.done():
                                raise RuntimeError('release did not wait for attachment')
                        else:
                            time.sleep(2.2)
                            active = call('snapshot')
                            if len(orphans(active))!=1:
                                raise RuntimeError('missing in-flight object')
                            if sid == 'S17':
                                call('advance', seconds=121)
                            if call('recover') != (0 if self.mode=='D' else -1):
                                raise RuntimeError('active upload unprotected')
                            if sid == 'S11' and orphans(call('snapshot')) != orphans(active):
                                raise RuntimeError('in-flight object removed')
                    finally:
                        call('resume')
                    pending.result(12)
                    if sid == 'S08':
                        release.result(12)
                    if sid != 'S17':
                        expected_live += 1
            elif sid == 'S09':
                target = call('upload',owner=owner)
                copy = call('share',id=target,owner=owner,receiver=other)
                call('release',id=target)
                middle = call('snapshot')
                if not any(f['id']==copy and f['obj'] in middle['objects'] for f in middle['files']):
                    raise RuntimeError('shared object lost')
                call('release',id=copy)
            elif sid == 'S10':
                target = call('upload',owner=owner)
                with futures.ThreadPoolExecutor(2) as pool:
                    if self.mode=='B':
                        ids = list(pool.map(lambda _: call('replay',id=target), range(2)))
                        if ids != [target,target]:
                            raise RuntimeError('replay changed ID')
                    list(pool.map(lambda _: call('release',id=target),range(2)))
            elif sid in ('S12','LOAD'):
                owners = [call('owner') for _ in range(concurrency)]
                if sid=='S12':
                    relay.fault='outage'
                with futures.ThreadPoolExecutor(concurrency+4) as pool:
                    writes = [pool.submit(call,'upload',owner=o,expected=500 if sid=='S12' else 200) for o in owners]
                    time.sleep(.2)
                    reads = [pool.submit(call,'usage',expected=0 if sid=='S12' else 200,owner=other) for _ in range(4)]
                    for task in writes:
                        task.result(22)
                    for task in reads:
                        task.result(22)
                relay.fault='pass'
                if sid=='LOAD' or self.mode=='B':
                    expected_live += concurrency
            else:
                raise ValueError(sid)
            observed = observed or time.monotonic()
            initial = call('snapshot')
            if self.mode == 'D':
                if sid == 'S12' and len(initial['jobs']) != concurrency:
                    raise RuntimeError('missing failed upload reservations')
                if sid in ('S01','S02','S03','S06','S13','S15','S16','S17','S18') and len(initial['jobs']) != 1:
                    raise RuntimeError('missing durable recovery record')
                if sid == 'S01' and not initial['jobs'][0]['recheck']:
                    raise RuntimeError('immediate compensation missing')
                if sid == 'S13' and (orphans(initial) or any(e['method']=='PUT' for e in relay.events)):
                    raise RuntimeError('PUT before reserved halt')
                if sid == 'S14' and (initial['jobs'] or len(initial['files']) != expected_live):
                    raise RuntimeError('committed file missing')
                if sid in ('S15','S16','S17','S18') and len(initial['files']) != expected_live:
                    raise RuntimeError('failed upload visible')
            if sid in ('S04','S05','S07'):
                row = next(f for f in initial['files'] if f['id']==target)
                if row['status']!='DELETED' or not row['cleanup_retry_at'] or (row['obj'] in initial['objects']) != (sid!='S05'):
                    raise RuntimeError('unexpected persisted deletion state')
            if sid=='S07':
                self.restart()
            if sid in ('S03','S06') and self.mode=='B':
                expected_live += 1
            if sid in ('S02','S03','S06') and not orphans(initial):
                raise RuntimeError('missing uncommitted object')
            if sid=='S01' and orphans(initial):
                raise RuntimeError('rollback compensation failed')
            if sid=='S10' and sum(e['method']=='DELETE' for e in relay.events)!=1:
                raise RuntimeError('duplicate physical delete')
            if sid in ('S04','S05','S07'):
                time.sleep(.15)
            if self.mode=='C' and orphans(initial):
                time.sleep(2.2)
            if self.mode == 'D' and initial['jobs']:
                if sid == 'S15':
                    call('fail', enabled='true')
                call('advance', seconds=121)
                call('recover')
                retry_calls += 1
                if sid == 'S15':
                    if not call('snapshot')['jobs'][0]['attempts']:
                        raise RuntimeError('failed claim missing')
                    self.restart()
                    call('advance', seconds=122)
                    with futures.ThreadPoolExecutor(2) as pool:
                        list(pool.map(lambda _: call('recover'), range(2)))
                    retry_calls += 2
                if sid == 'S16':
                    if orphans(call('snapshot')) or not call('snapshot')['jobs'][0]['recheck']:
                        raise RuntimeError('late PUT released before first compensation')
                    relay.release.set()
                    deadline = time.monotonic()+8
                    while not orphans(call('snapshot')):
                        if time.monotonic() > deadline:
                            raise RuntimeError('late PUT not observed')
                        time.sleep(.05)
                    if not all(e.get('status')==200 for e in relay.events if e['action']=='late'):
                        raise RuntimeError('late PUT still outstanding')
                if call('snapshot')['jobs']:
                    call('advance', seconds=601)
                if sid == 'S18':
                    call('recover')
                    retry_calls += 1
                    after_second = call('snapshot')
                    if orphans(after_second) or sum(e['method']=='DELETE' and e.get('status')==204 for e in relay.events)!=2:
                        raise RuntimeError('two completed deletes required')
                    if self.after_final:
                        call('advance', seconds=3601)
                        call('recover')
                        retry_calls += 1
                        if call('snapshot')['jobs']:
                            raise RuntimeError('tracking has not expired')
                    relay.release.set()
                    deadline = time.monotonic()+8
                    while time.monotonic()<deadline:
                        late = call('snapshot')
                        if len(orphans(late))==1 and all(e.get('status')==200 for e in relay.events if e['action']=='late'):
                            break
                        time.sleep(.05)
                    else:
                        raise RuntimeError('late PUT not observed')
                    if not any(f['id']==copy and f['obj'] in late['objects'] for f in late['files']):
                        raise RuntimeError('shared reference missing')
                    call('advance', seconds=3601)
            if fault or sid=='S11':
                retry_calls += 1
                call('recover')
            if self.mode == 'D' and initial['jobs'] and sid!='S18':
                call('advance', seconds=3601)
                call('recover')
                retry_calls += 1
            if sid=='S11' and self.mode=='C':
                call('recover')
                retry_calls += 1
            final = call('snapshot')
            if sid=='S10' or (self.mode=='D' and fault):
                retry_calls += 1
                call('recover')
                if call('snapshot')!=final:
                    raise RuntimeError('duplicate execution changed state')
            elapsed = (time.monotonic()-start)*1000
            invalid = missing(final)
            lost = len(set(before['objects'])-set(final['objects']))
            if sid=='S11':
                lost += len(orphans(active)-set(final['objects']))
            pending = sum(f['status']=='DELETED' for f in final['files']) + sum(j['state']!='DONE' for j in final['jobs'])
            duplicates = max(0,len(final['objects'])-expected_live)
            read_errors = sum(q['status']!=200 for q in self.calls if q['route']=='usage')
            recovered = not (invalid or lost or pending or orphans(final) or duplicates or len(final['files'])!=expected_live or read_errors)
            if recovered and fault:
                recovery_ms = (time.monotonic()-observed)*1000
            end = call('meters')
            delta = {key: end[key]-meters[key] for key in end if key.endswith(('.count','.ms')) and key in meters}
            if sid in ('S03','S07','S13','S14','S15'):
                delta = {}
            writes = {key: value-writes_before[key] for key,value in call('writes').items()}
            puts = [e['path'] for e in relay.events if e['method']=='PUT']
            first_response = min((q['completed']-q['ms']/1000 for q in self.calls),default=start)
            window = max((q['completed'] for q in self.calls),default=start)-first_response
            failed_jobs = sum(q['status']!=200 for q in self.calls if q['route']=='upload')
            failed_jobs += int(sid in ('S04','S05','S07'))
            return dict(mode=self.mode, scenario=sid, passed=recovered, fault=fault,
                        late_put=late, after_second=after_second if sid=='S18' else None,
                        in_flight=active if sid=='S11' else None,
                        upload_successes=sum(q['status']==200 for q in self.calls if q['route']=='upload'),
                        sdk_repeated_puts=len(puts)-len(set(puts)),failed_requests=sum(q['status']!=200 for q in self.calls),
                        failed_jobs=failed_jobs, recovered_jobs=failed_jobs if recovered else 0,
                        request_window_ms=window*1000,
                        initial_orphans=len(orphans(initial)), orphans=len(orphans(final)),
                        missing=invalid, lost=lost, pending=pending, duplicates=duplicates, read_errors=read_errors,
                        recovery_ms=recovery_ms, elapsed_ms=elapsed, retries=retry_calls,
                        db_writes=writes, before=before, initial=initial, final=final, meters=delta, samples=self.samples,
                        requests=self.calls, s3=relay.events)
        finally:
            done.set()
            sampler.join(25)
            relay.fault='pass'
            relay.release.set()


def orphans(state):
    return set(state['objects'])-{f['obj'] for f in state['files']}


def missing(state):
    return sum(f['obj'] not in state['objects'] and f['status']!='DELETED' for f in state['files'])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('suite', choices=['all','baseline','comparison','load','production'])
    parser.add_argument('--smoke',action='store_true')
    parser.add_argument('--after-final',action='store_true',help='S18 negative control after all tracking expires')
    parser.add_argument('--scenario',choices=[f'S{i:02}' for i in range(1,19)]+['LOAD'])
    parser.add_argument('--repeat',type=int)
    parser.add_argument('--concurrency',type=int,default=8)
    parser.add_argument('--mysql',type=int,required=True)
    parser.add_argument('--s3',type=int,required=True)
    args=parser.parse_args()
    if args.after_final and (args.scenario!='S18' or args.suite!='production'):
        parser.error('--after-final requires production --scenario S18')
    repeats=args.repeat if args.repeat is not None else (1 if args.smoke else 3)
    if not 1<=repeats<=100 or not 1<=args.concurrency<=32:
        parser.error('repeat 1..100, concurrency 1..32')
    modes={'baseline':'A','comparison':'BC','all':'ABCD','load':'ABCD','production':'D'}[args.suite]
    scenarios = [f'S{i:02}' for i in range(1,19)]+['LOAD']
    if 'D' not in modes and args.scenario in scenarios[12:-1]:
        parser.error('S13–S18 require D')
    if args.suite=='load':
        scenarios=['LOAD','S12']
    if args.smoke:
        scenarios=['S02','S03','S06','S11','S12']
    if args.scenario:
        scenarios=[args.scenario]
    out=ROOT/'results'/(datetime.datetime.now().strftime('%Y%m%d-%H%M%S')+'-'+uuid.uuid4().hex[:8])
    for folder in ('baseline','candidates','logs','metrics'):
        (out/folder).mkdir(parents=True)
    print(out,flush=True)
    meta=dict(start=now(),git=subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),
              production_sources={str(p.relative_to(ROOT.parent.parent)):hashlib.sha256(p.read_bytes()).hexdigest()
                                  for p in sorted((ROOT.parent.parent/'src/main').rglob('*')) if p.is_file()},
              baseline_git='99b8e386fe5e35746faf5ba06bb6146f60ddb970',
              production_dirty=bool(subprocess.check_output(['git','status','--porcelain','--','../../src'])),
              after_final=args.after_final, modes=modes, scenarios=scenarios, repeat=repeats, concurrency=args.concurrency,
              java=subprocess.check_output(['java','-version'],stderr=subprocess.STDOUT,text=True).splitlines()[0],
              platform=platform.platform(), cpu=os.cpu_count(), memory_bytes=subprocess.check_output(
                  ['sysctl','-n','hw.memsize'],text=True).strip() if platform.system()=='Darwin' else
                  int(Path('/proc/meminfo').read_text().split()[1])*1024,
              images=['mysql:8.4','localstack/localstack:4.6.0'] if args.s3 else ['local-mysql','http-fixture'],
              policy=dict(pool=4,connection_wait_ms=2500,put_attempts=2,delete_attempts_abc=2,delete_attempts_d=4,put_timeout_s=5,attempt_timeout_s=2,
                          delete_timeout_s=15,delete_attempt_s=5,retry_delay_ms=100,grace_s=2,
                          d_virtual_grace_s=120,d_virtual_recheck_s=600,d_final_advance_s=3601, response_delay_s=6,outage_status=503,outage_delay_s=1))
    save(out/'metadata.json',meta)
    relay=proxy.start(args.s3)
    def deadline(*_):
        raise TimeoutError('scenario exceeded 150 seconds')
    signal.signal(signal.SIGALRM,deadline)
    errors=0
    try:
        for mode in modes:
            with (out/'logs'/f'{mode}.log').open('w',buffering=1) as log:
                worker=Worker(mode,args.mysql,relay,log)
                worker.after_final=args.after_final
                try:
                    worker.start()
                    if mode==modes[0]:
                        worker.call('bucket')
                    owner=worker.call('reset')
                    worker.call('upload',owner=owner)
                    meta['mysql']=worker.call('snapshot')['mysql']
                    for sid in scenarios:
                        if mode != 'D' and sid in ('S13','S14','S15','S16','S17','S18'):
                            continue
                        for run in range(repeats):
                            name=f'{mode}-{sid}-{run+1}'
                            try:
                                signal.alarm(150)
                                row=worker.run(sid,args.concurrency)
                            except Exception:
                                traceback.print_exc(file=log)
                                errors+=1
                                row=dict(mode=mode,scenario=sid,passed=False,error='see logs')
                                worker.stop()
                            finally:
                                signal.alarm(0)
                            print(name,'ERROR' if 'error' in row else 'PASS' if row['passed'] else 'FAIL',flush=True)
                            save(out/('baseline' if mode=='A' else 'candidates')/(name+'.json'),row)
                            if 'error' in row:
                                worker.start()
                finally:
                    worker.stop()
    finally:
        relay.shutdown()
        meta['end']=now()
        meta['errors']=errors
        save(out/'metadata.json',meta)
        report(out)
    return int(errors>0)


if __name__=='__main__':
    sys.exit(main())
