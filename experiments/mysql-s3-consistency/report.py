import csv
import json
import math
import statistics
from pathlib import Path
import sys


def percentile(values, p):
    return sorted(values)[math.ceil(p*len(values))-1] if values else 'N/A'


def report(out):
    rows=[json.loads(p.read_text()) for folder in ('baseline','candidates') for p in (out/folder).glob('*.json')]
    groups={}
    for row in rows:
        groups.setdefault((row['mode'],row['scenario']),[]).append(row)
    table=[]
    for (mode,sid), group in sorted(groups.items()):
        valid=[r for r in group if 'error' not in r]
        passed=[r for r in valid if r['passed']]
        samples=[s for r in valid for s in r['samples']]
        requests=[q for r in valid for q in r['requests']]
        operations=[e for r in valid for e in r['s3']]
        times=[q['ms'] for q in requests if q['route']=='upload']
        reads=[q['ms'] for q in requests if q['route']=='usage']
        def total(key):
            return sum(r[key] for r in valid) if valid and all(key in r for r in valid) else 'N/A'
        def peak(key):
            return max((s[key] for s in samples if key in s),default='N/A')
        def mean(key):
            values=[r[key] for r in valid if r[key] is not None]
            return round(statistics.mean(values),2) if values else 'N/A'
        def duration(name):
            values=[r['meters'] for r in valid if name+'.count' in r['meters']]
            count=sum(v[name+'.count'] for v in values)
            return round(sum(v[name+'.ms'] for v in values)/count,2) if count else 'N/A'
        def writes(key):
            return sum(r['db_writes'][key] for r in valid) if valid and all(key in r.get('db_writes',{}) for r in valid) else 'N/A'
        def counter(key):
            return sum(r['meters'].get(key+'.count',0) for r in valid) if valid and all(r['meters'] for r in valid) else 'N/A'
        table.append(dict(mode=mode,scenario=sid,runs=len(group),passed=len(passed),errors=len(group)-len(valid),
                          recovered_pct=round(100*len(passed)/len(group),2) if sid in [f'S{i:02}' for i in range(1,8)] else 'N/A',
                          recovery_ms=mean('recovery_ms'),completion_ms=mean('elapsed_ms'),
                          initial_orphans=total('initial_orphans'),orphans=total('orphans'),
                          missing=total('missing'),lost=total('lost'),duplicates=total('duplicates'),
                          pending=total('pending'),recovery_passes=total('retries'),
                          upload_successes=total('upload_successes'),
                          sdk_retries=sum(e['sdk_attempt']>1 for e in operations) if operations and all(
                              e.get('sdk_attempt') is not None for e in operations) else 'N/A',
                          failed_requests=total('failed_requests'),read_errors=total('read_errors'),
                          failed_jobs=total('failed_jobs'),recovered_jobs=total('recovered_jobs'),
                          repeated_puts=total('sdk_repeated_puts'),threads_peak=peak('tomcat.threads.busy'),
                          upload_p50=percentile(times,.5),upload_p95=percentile(times,.95),upload_p99=percentile(times,.99),
                          read_p50=percentile(reads,.5),read_p99=percentile(reads,.99),
                          pool_timeouts=counter('hikaricp.connections.timeout'),
                          recovery_retries=counter('pabom.upload.recovery.retries'),
                          **{k:writes(k) for k in ('innodb_rows_inserted','innodb_rows_updated','innodb_rows_deleted')},
                          read_p95=percentile(reads,.95),http_s=round(1000*len(requests)/total('request_window_ms'),2) if valid and total('request_window_ms')!='N/A' else 'N/A',
                          tx_ms=duration('lab.tx'),connection_ms=duration('hikaricp.connections.usage'),
                          pending_peak=peak('hikaricp.connections.pending'),active_peak=peak('hikaricp.connections.active'),
                          cpu_peak=peak('process.cpu.usage'),jvm_bytes=peak('jvm.memory.used'),
                          **{m:sum(e['method']==m for e in operations) if valid else 'N/A' for m in ('PUT','GET','DELETE')}))
    if table:
        with (out/'comparison.csv').open('w') as file:
            writer=csv.DictWriter(file,fieldnames=list(table[0]))
            writer.writeheader()
            writer.writerows(table)
    lines=['# MySQL / S3','', '|방식|시나리오|통과/전체|복구율 %|복구 ms|미복구 고아|누락|오삭제|업로드 P95 ms|DB 점유 ms|S3 호출|',
           '|---|---|---|---|---|---|---|---|---|---|---|']
    for r in table:
        calls=sum(r[k] for k in ('PUT','GET','DELETE')) if r['PUT']!='N/A' else 'N/A'
        lines.append('|{mode}|{scenario}|{passed}/{runs}|{recovered_pct}|{recovery_ms}|{orphans}|{missing}|{lost}|{upload_p95}|{connection_ms}|'.format(**r)+str(calls)+'|')
    lines.extend(['','## 방식별 결과','','|방식|복구 통과/전체 S01–S07|정상 조회 실패|실행 오류|',
                  '|---|---|---|---|'])
    for mode in sorted({r['mode'] for r in table}):
        subset=[r for r in table if r['mode']==mode]
        faults=[r for r in subset if r['recovered_pct']!='N/A']
        recovery=str(sum(r['passed'] for r in faults))+'/'+str(sum(r['runs'] for r in faults)) if faults else 'N/A'
        reads=[r['read_errors'] for r in subset if r['scenario'] in ('S12','LOAD')]
        errors=sum(r['errors'] for r in subset)
        lines.append(f'|{mode}|{recovery}|{sum(reads) if reads and "N/A" not in reads else "N/A"}|{errors}|')
    (out/'summary.md').write_text('\n'.join(lines)+'\n')


if __name__=='__main__':
    report(Path(sys.argv[1]))
