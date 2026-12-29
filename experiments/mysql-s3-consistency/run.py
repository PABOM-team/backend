import argparse
import concurrent.futures as futures
import datetime
import http.client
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

    def start(self):
        cp = '.classes'+os.pathsep+Path('.classpath').read_text()
        args = ['java', '-Xmx512m', '-XX:ActiveProcessorCount=2', '-Djava.awt.headless=true',
                '-Dlab.mode='+self.mode, '-Dlab.mysql='+str(self.db),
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
            method = 'GET' if route in ('snapshot','meters','usage','actuator/health') else 'POST'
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
        if sid=='S11':
            # Exercise a second LIST page with legitimate temporary files.
            for _ in range(2):
                call('upload',owner=other)
        before = call('snapshot')
        self.calls, self.samples = [], []
        relay.events = []
        meters = call('meters')
        done = threading.Event()
        sampler = threading.Thread(target=self.sample, args=(done,), daemon=True)
        sampler.start()
        start = time.monotonic()
        fault = sid in ('S01','S02','S03','S04','S05','S06','S07','S12')
        target = None
        expected_live = len(before['files'])
        retry_calls = 0
        observed = None
        recovery_ms = None
        try:
            if sid in ('S01','S02'):
                call('fail', enabled=str(sid=='S02').lower())
                call('upload', expected=500, owner=owner, inject='rollback')
                call('fail', enabled='false')
            elif sid == 'S03':
                try:
                    call('upload', owner=owner, inject='kill')
                except http.client.RemoteDisconnected:
                    if self.process.wait(8) != 73:
                        raise RuntimeError('halt hook failed')
                    observed = time.monotonic()
                else:
                    raise RuntimeError('missing halt')
                self.start()
            elif sid in ('S04','S05','S07'):
                target = call('upload', owner=owner)
                call('release', id=target, inject='dbfail' if sid=='S05' else 'delete')
            elif sid == 'S06':
                relay.fault = 'lost'
                call('upload', owner=owner, expected=500)
                relay.fault = 'pass'
                if not any(e.get('status')==200 and e['action']=='lost' for e in relay.events):
                    raise RuntimeError('PUT was not confirmed upstream')
            elif sid in ('S08','S11'):
                with futures.ThreadPoolExecutor(2) as pool:
                    if sid == 'S08':
                        target = call('upload', owner=owner)
                        pending = pool.submit(call,'attach',id=target,owner=owner,hold='true')
                    else:
                        pending = pool.submit(call,'upload',owner=owner,inject='pause')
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
                            if call('recover') != -1:
                                raise RuntimeError('active upload unprotected')
                    finally:
                        call('resume')
                    pending.result(12)
                    if sid == 'S08':
                        release.result(12)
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
            if fault or sid=='S11':
                retry_calls += 1
                call('recover')
            if sid=='S11' and self.mode=='C':
                call('recover')
                retry_calls += 1
            final = call('snapshot')
            if sid=='S10':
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
            if sid in ('S03','S07'):
                delta = {}
            puts = [e['path'] for e in relay.events if e['method']=='PUT']
            first_response = min((q['completed']-q['ms']/1000 for q in self.calls),default=start)
            window = max((q['completed'] for q in self.calls),default=start)-first_response
            failed_jobs = sum(q['status']!=200 for q in self.calls if q['route']=='upload')
            failed_jobs += int(sid in ('S04','S05','S07'))
            return dict(mode=self.mode, scenario=sid, passed=recovered, fault=fault,
                        in_flight=active if sid=='S11' else None,
                        sdk_repeated_puts=len(puts)-len(set(puts)),failed_requests=sum(q['status']!=200 for q in self.calls),
                        failed_jobs=failed_jobs, recovered_jobs=failed_jobs if recovered else 0,
                        request_window_ms=window*1000,
                        initial_orphans=len(orphans(initial)), orphans=len(orphans(final)),
                        missing=invalid, lost=lost, pending=pending, duplicates=duplicates, read_errors=read_errors,
                        recovery_ms=recovery_ms, elapsed_ms=elapsed, retries=retry_calls,
                        before=before, initial=initial, final=final, meters=delta, samples=self.samples,
                        requests=self.calls, s3=relay.events)
        finally:
            done.set()
            sampler.join(25)
            relay.fault='pass'


def orphans(state):
    return set(state['objects'])-{f['obj'] for f in state['files']}


def missing(state):
    return sum(f['obj'] not in state['objects'] and f['status']!='DELETED' for f in state['files'])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('suite', choices=['all','baseline','comparison','load'])
    parser.add_argument('--smoke',action='store_true')
    parser.add_argument('--scenario',choices=[f'S{i:02}' for i in range(1,13)]+['LOAD'])
    parser.add_argument('--repeat',type=int)
    parser.add_argument('--concurrency',type=int,default=8)
    parser.add_argument('--mysql',type=int,required=True)
    parser.add_argument('--s3',type=int,required=True)
    args=parser.parse_args()
    repeats=args.repeat if args.repeat is not None else (1 if args.smoke else 3)
    if not 1<=repeats<=100 or not 1<=args.concurrency<=32:
        parser.error('repeat 1..100, concurrency 1..32')
    modes={'baseline':'A','comparison':'BC','all':'ABC','load':'ABC'}[args.suite]
    scenarios = [f'S{i:02}' for i in range(1,13)]+['LOAD']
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
              modes=modes, scenarios=scenarios, repeat=repeats, concurrency=args.concurrency,
              java=subprocess.check_output(['java','-version'],stderr=subprocess.STDOUT,text=True).splitlines()[0],
              platform=platform.platform(), cpu=os.cpu_count(), memory_bytes=subprocess.check_output(
                  ['sysctl','-n','hw.memsize'],text=True).strip() if platform.system()=='Darwin' else
                  int(Path('/proc/meminfo').read_text().split()[1])*1024,
              images=['mysql:8.4','localstack/localstack:4.6.0'] if args.s3 else ['local-mysql','http-fixture'],
              policy=dict(pool=4,connection_wait_ms=2500,attempts=2,put_timeout_s=5,attempt_timeout_s=2,
                          delete_timeout_s=15,delete_attempt_s=5,retry_delay_ms=100,grace_s=2,
                          response_delay_s=6,outage_status=503,outage_delay_s=1))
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
                try:
                    worker.start()
                    if mode==modes[0]:
                        worker.call('bucket')
                    owner=worker.call('reset')
                    worker.call('upload',owner=owner)
                    meta['mysql']=worker.call('snapshot')['mysql']
                    for sid in scenarios:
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
