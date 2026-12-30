"""Starts a single temporary HTTPS origin. Only test data, no external remotes or accounts."""
from base64 import b64encode
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
from urllib.parse import urlsplit
import os
import ssl
import subprocess


def run(*argv, **kwargs):
    return subprocess.run(argv, check=True, **kwargs)


class Origin(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_GET(self):
        url = urlsplit(self.path)
        if url.path not in ('/org/source.git/info/refs', '/org/source.git/git-upload-pack'):
            return self.send_error(404)
        if self.headers.get('Authorization') != 'Basic ' + b64encode(b'fixture:fixture-read-only').decode():
            return self.send_error(403)
        seen.add(self.command)
        body = self.rfile.read(int(self.headers.get('Content-Length', '0')))
        env = dict(PATH=os.environ['PATH'], GIT_PROJECT_ROOT=str(tmp), GIT_HTTP_EXPORT_ALL='1',
                   REQUEST_METHOD=self.command, PATH_INFO=url.path, QUERY_STRING=url.query,
                   CONTENT_TYPE=self.headers.get('Content-Type', ''), CONTENT_LENGTH=str(len(body)),
                   HTTP_GIT_PROTOCOL=self.headers.get('Git-Protocol', ''))
        reply = run('git', 'http-backend', env=env, input=body, stdout=subprocess.PIPE).stdout
        header, payload = reply.split(b'\r\n\r\n', 1)
        self.send_response(200)
        for row in header.decode().splitlines():
            name, value = row.split(':', 1)
            self.send_header(name, value.strip())
        self.send_header('Content-Length', str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    do_POST = do_GET


with TemporaryDirectory() as stage:
    tmp = Path(stage)
    repo = tmp / 'org' / 'source.git'
    repo.mkdir(parents=True)
    for args in [('init', '-q', '-b', 'main'), ('add', '-f', 'note.txt', '.env'),
                 ('-c', 'user.email=local@localhost', '-c', 'user.name=Fixture', 'commit', '-qm', 'snapshot')]:
        (repo / 'note.txt').write_text('import verified\n')
        (repo / '.env').write_text('excluded')
        run('git', '-C', repo, *args)
    cert = tmp / 'ca.pem'
    key = tmp / 'tls.key'
    run('openssl', 'req', '-nodes', '-new', '-x509', '-days', '1', '-newkey', 'rsa:2048',
        '-keyout', key, '-out', cert, '-subj', '/CN=localhost', '-addext', 'subjectAltName=IP:127.0.0.1',
        stderr=subprocess.DEVNULL)
    cp = f"{tmp}/classes:libs/*:{os.environ['ANDROID_JAR']}"
    run('bash', 'tools/resources.sh', tmp)
    run('javac', '--release', '11', '-cp', cp, '-d', tmp / 'classes', tmp / 'gen/dev/spike/codex/R.java',
        *Path('app/src/main/java/dev/spike/codex').glob('*.java'), 'tests/PrivateGit121.java')
    seen = set()
    with ThreadingHTTPServer(('127.0.0.1', 0), Origin) as server:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(cert, key)
        server.socket = ctx.wrap_socket(server.socket, server_side=True)
        Thread(target=server.serve_forever, daemon=True).start()
        try:
            run('java', '-cp', cp, 'dev.spike.codex.PrivateGit121', os.environ['CACHE_RUNTIME'],
                os.environ['CACHE_PUBLIC'], cert, str(server.server_port), timeout=155)
            if seen != {'GET', 'POST'}:
                raise RuntimeError('incomplete HTTPS exchange')
            print('PASS: loopback TLS Git GET and POST authenticated, no external provider')
        finally:
            server.shutdown()
