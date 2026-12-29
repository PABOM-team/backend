"""Focused comparisons on the dedicated lab database, separate from the scenario reports."""
import argparse
import datetime
from pathlib import Path
import statistics
import subprocess
import time
import uuid
from concurrent.futures import ThreadPoolExecutor

import proxy
from run import Worker, save


def query(worker):
    rows = worker.call('query-cost')
    for row in rows:
        row['median_ms'] = statistics.median(row['ns']) / 1e6
        row['avg_connection_ms'] = row['connection_ms'] / row['connections']
    return rows


def schedule(worker):
    relay = worker.relay
    relay.events = []
    relay.delete_delay = .08
    worker.call('batch')
    end = time.monotonic() + 30
    while time.monotonic() < end:
        state = worker.call('ticks')
        if not state['remaining']:
            break
        time.sleep(.1)
    else:
        raise TimeoutError('recovery batch')
    time.sleep(.4)
    ticks = worker.call('ticks')['ticks']
    gaps = [(b-a)/1e6 for a,b in zip(ticks,ticks[1:])]
    deletes = [e for e in relay.events if e['method']=='DELETE']
    if len(deletes)!=50 or any(e.get('status')!=204 for e in deletes):
        raise RuntimeError('incomplete batch')
    return dict(tick_gaps_ms=gaps, max_tick_gap_ms=max(gaps), deletes=deletes,
                batch_ms=(deletes[-1]['time']-deletes[0]['time'])*1000, meters=worker.call('meters'))


def retry(worker, attempts):
    relay = worker.relay
    samples = []
    for failures in (1,2,3):
        for _ in range(3):
            owner = worker.call('reset')
            target = worker.call('upload',owner=owner)
            relay.events = []
            relay.delete_failures = failures
            relay.delete_delay = .1
            before = worker.call('meters')
            with ThreadPoolExecutor(2) as pool:
                deletion = pool.submit(worker.call,'release',id=target)
                deadline = time.monotonic()+5
                while not relay.events and time.monotonic()<deadline:
                    time.sleep(.002)
                if not relay.events:
                    raise RuntimeError('no DELETE')
                wait_us = worker.call('lock',id=target)
                deletion.result()
            after = worker.call('meters')
            initial = worker.call('snapshot')
            success = not initial['files'] and not initial['objects']
            if not success:
                if initial['files'][0]['status']!='DELETED':
                    raise RuntimeError('missing deferred cleanup')
                relay.delete_failures = 0
                time.sleep(.15)
                worker.call('recover')
                if worker.call('snapshot')['files'] or worker.call('snapshot')['objects']:
                    raise RuntimeError('failed deferred cleanup')
            delta = {k: v-before.get(k,0) for k,v in after.items() if k.endswith(('.ms','.count'))}
            samples.append(dict(attempts=attempts, failures=failures, success=success,
                                lock_wait_ms=wait_us/1000, meters=delta, events=relay.events))
    return samples


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--mysql',type=int,required=True)
    parser.add_argument('--s3',type=int,required=True)
    parser.add_argument('--only',choices=['query','schedule','retry'])
    args = parser.parse_args()
    out = Path('results')/(datetime.datetime.now().strftime('%Y%m%d-%H%M%S')+'-'+uuid.uuid4().hex[:8])
    out.mkdir(parents=True)
    print(out,flush=True)
    save(out/'metadata.json',dict(git=subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),
         dirty=bool(subprocess.check_output(['git','status','--porcelain','--','../../src'])),
         only=args.only, rows=100000, shared=10000, samples_per_case=20, batch=50, tick_ms=100,
         batch_delete_delay_ms=80, retry_delete_delay_ms=100, retry_repeats=3))
    relay = proxy.start(args.s3)
    try:
        with (out/'probe.log').open('w',buffering=1) as log:
            worker = Worker('D',args.mysql,relay,log)
            for kind,attempts in [('query',2),('schedule',2),('retry',2),('retry',4)]:
                if args.only and args.only!=kind:
                    continue
                worker.options = ['-Dlab.probe=true',f'-Dlab.attempts={attempts}',
                                  f'-Dlab.scheduling={str(kind=="schedule").lower()}']
                relay.delete_delay = 0
                relay.delete_failures = 0
                try:
                    worker.start()
                    worker.call('bucket')
                    worker.call('reset')
                    if kind=='query':
                        result = query(worker)
                    elif kind=='schedule':
                        result = schedule(worker)
                    else:
                        result = retry(worker,attempts)
                    save(out/f'{kind}-{attempts}.json',result)
                    print(kind,attempts,'complete',flush=True)
                finally:
                    worker.stop()
    finally:
        relay.shutdown()


if __name__=='__main__':
    main()
