"""Loopback-only S3 relay. Delay the response after the upstream PUT has succeeded."""
import datetime
import http.client
import re
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Relay(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def log_message(self, *args):
        pass

    def do_PUT(self):
        self.forward()

    do_GET = do_DELETE = do_PUT

    def forward(self):
        body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        path = urllib.parse.urlsplit(self.path)
        put = self.command == 'PUT' and path.path.startswith('/pabom-lab/files/')
        attempt = re.search(r'\battempt=(\d+)', self.headers.get('amz-sdk-request', ''))
        event = dict(method=self.command, path=path.path, time=time.time(),
                     sdk_attempt=int(attempt.group(1)) if attempt else None,
                     action=self.server.fault if put else 'pass')
        self.server.events.append(event)
        if event['action'] == 'late':
            self.server.release.wait(20)
        if self.command == 'DELETE' and self.server.delete_delay:
            time.sleep(self.server.delete_delay)
        if self.command == 'DELETE' and self.server.delete_failures:
            self.server.delete_failures -= 1
            event['action'] = 'delete-fault'
            status, headers, data = 503, [], b'<Error><Code>SlowDown</Code></Error>'
        elif event['action'] == 'outage':
            time.sleep(1)
            status, headers, data = 503, [], b'<Error><Code>SlowDown</Code></Error>'
        elif self.server.upstream:
            conn = http.client.HTTPConnection('127.0.0.1', self.server.upstream, timeout=8)
            try:
                conn.request(self.command, self.path, body, dict(self.headers))
                response = conn.getresponse()
                status, headers, data = response.status, response.getheaders(), response.read()
            finally:
                conn.close()
        else:
            status, headers, data = self.fixture(path, body)
        event['status'] = status
        if event['action'] == 'lost' and status == 200:
            time.sleep(6)
        try:
            self.send_response(status)
            for key, value in headers:
                if key.lower() not in ('content-length', 'transfer-encoding', 'connection'):
                    self.send_header(key, value)
            self.send_header('Content-Length', str(len(data)))
            self.send_header('Connection', 'close')
            self.close_connection = True
            self.end_headers()
            self.wfile.write(data)
        except (BrokenPipeError, ConnectionResetError):
            event['disconnected'] = True

    def fixture(self, path, body):
        # Small in-memory HTTP fixture for local MySQL smoke tests only.
        key = path.path.removeprefix('/pabom-lab').lstrip('/')
        objects = self.server.objects
        if self.command == 'PUT':
            if key:
                objects[key] = (datetime.datetime.now(datetime.timezone.utc).isoformat(), body)
            return 200, [('ETag', '"fixture"')], b''
        if self.command == 'DELETE':
            objects.pop(key, None)
            return 204, [], b''
        args = urllib.parse.parse_qs(path.query)
        prefix = args.get('prefix', [''])[0]
        marker = args.get('continuation-token', [''])[0]
        keys = sorted(k for k in objects.copy() if k.startswith(prefix) and k > marker)
        page = keys[:int(args.get('max-keys', [1000])[0])]
        more = len(keys) > len(page)
        xml = '<ListBucketResult><IsTruncated>'+str(more).lower()+'</IsTruncated>'
        for k in page:
            xml += f'<Contents><Key>{k}</Key><LastModified>{objects[k][0]}</LastModified></Contents>'
        if more:
            xml += f'<NextContinuationToken>{page[-1]}</NextContinuationToken>'
        return 200, [('Content-Type', 'application/xml')], (xml+'</ListBucketResult>').encode()


def start(upstream):
    server = ThreadingHTTPServer(('127.0.0.1', 0), Relay)
    server.upstream = upstream
    server.objects = {}
    server.events = []
    server.delete_delay = 0
    server.delete_failures = 0
    server.release = threading.Event()
    server.fault = 'pass'
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server
