"""Real HTTP, read-only test. Run from a private terminal with --run.
Passwords are prompted invisibly; never use command-line password arguments.
--anonymous-only permits credential-free partial verification, not a full PASS.
No inserts, resets, migrations, payment submissions, or order transitions.
"""
import argparse
import getpass
import http.cookiejar
import json
import os
from pathlib import Path
import re
import signal
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parents[4]
TARGET = 'firststep_tcg_orders_test'
APP = 'firststep-admin-payments-readonly'


class DiagnosticFailure(AssertionError):
    """Only locally constructed, secret-free messages may be persisted."""


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None  # Record the actual status, never a followed login redirect.


def safe_value(value):
    # Never serialize arbitrary server strings, dictionaries, bodies or credentials.
    if value is None or type(value) in (bool, int, float):
        return value
    return '<' + type(value).__name__ + ' value omitted>'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run', action='store_true', required=True)
    parser.add_argument('--anonymous-only', action='store_true')
    opts = parser.parse_args()
    env = {k: os.environ[k] for k in ('PATH', 'HOME', 'JAVA_HOME', 'LANG', 'LC_ALL') if k in os.environ}
    password = os.environ.get('DB_PASSWORD', '')
    if not password and (ROOT / '.env').is_file():
        for line in (ROOT / '.env').read_text().splitlines():
            if line.startswith('DB_PASSWORD='):
                password = line[len('DB_PASSWORD='):]
    if not password:
        raise SystemExit('STOP: existing DB credential unavailable')

    def sql(statement):
        result = subprocess.run(['psql', '-X', '-w', '-qAt', '-h', '127.0.0.1', '-U', 'firststep_app',
                                 '-d', TARGET, '-v', 'ON_ERROR_STOP=1'],
                                input="BEGIN READ ONLY; SELECT 1 / CASE WHEN current_database()='" + TARGET
                                + "' THEN 1 ELSE 0 END;" + statement + ';ROLLBACK;',
                                env=dict(env, PGPASSWORD=password, PGOPTIONS='-c default_transaction_read_only=on -c statement_timeout=10000'),
                                text=True, capture_output=True, timeout=20)
        if result.returncode:
            raise RuntimeError('Read-only target preflight failed; no credential or SQL output displayed')
        lines = result.stdout.strip().splitlines()
        assert lines[0] == '1', 'Wrong database'
        return json.loads('\n'.join(lines[1:]))

    before = sql("SELECT json_build_object('target',current_database(),'payments',(SELECT count(*) FROM payments),'admins',(SELECT count(*) FROM accounts WHERE role='ADMIN'),'customers',(SELECT count(*) FROM accounts WHERE role='CUSTOMER'))")
    assert before['target'] == TARGET, 'Preflight target mismatch'
    assert before['payments'] == 0, 'Preflight expects zero Payment rows; no data was changed'
    secrets = {}
    if not opts.anonymous_only:
        if not os.isatty(0):
            raise SystemExit('Use an interactive private Terminal for hidden password input')
        for role in ('admin', 'customer'):
            email = input('Synthetic ' + role + ' email: ').strip()
            # Do not permit a real account: the supplied identity must be in test namespace.
            if not email.endswith('@example.test'):
                raise SystemExit('Only synthetic @example.test accounts allowed')
            secrets[role] = (email, getpass.getpass('Synthetic ' + role + ' password (hidden): '))
    port = 18181
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', port))
    work = Path(tempfile.mkdtemp(prefix='firststep-admin-payments-http-'))
    work.chmod(0o700)
    report = {'target': TARGET, 'before': before, 'cases': [], 'http_requests': [],
              'full_authenticated_run': not opts.anonymous_only}
    proc = None
    failure = None
    stage = 'RUNTIME_CONFIG'
    try:
        jdbc = 'jdbc:postgresql://127.0.0.1:5432/' + TARGET + '?ApplicationName=' + APP + '&options=-c%20default_transaction_read_only%3Don'
        args = ['--spring.config.location=classpath:/application.properties', '--spring.profiles.active=admin-payments-http',
                '--spring.datasource.url=' + jdbc, '--spring.datasource.username=firststep_app',
                '--spring.datasource.driver-class-name=org.postgresql.Driver', '--spring.datasource.hikari.read-only=true',
                '--spring.jpa.hibernate.ddl-auto=validate', '--spring.flyway.enabled=false',
                '--app.orders.expiration-enabled=false', '--server.address=127.0.0.1', '--server.port=' + str(port),
                '--app.product-images.directory=' + str(work / 'images'), '--app.payment-slips.directory=' + str(work / 'slips')]
        serverenv = dict(env, SPRING_DATASOURCE_PASSWORD=password)
        assert not any(k in serverenv for k in ('ADMIN_EMAIL', 'ADMIN_PASSWORD')), 'AdminBootstrap environment must be absent'
        stage = 'JDBC_TARGET'
        assert sql('SELECT to_json(current_database())') == TARGET, 'Pre-start target mismatch'
        stage = 'SERVER_STARTUP'
        with (work / 'startup.log').open('w') as log:
            (work / 'startup.log').chmod(0o600)
            proc = subprocess.Popen(['mvn', '-B', '-ntp', '-DskipTests', 'spring-boot:run',
                                     '-Dspring-boot.run.arguments=' + ' '.join(args)], cwd=ROOT / 'backend',
                                    env=serverenv, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
            deadline = time.monotonic() + 75
            while time.monotonic() < deadline:
                content = (work / 'startup.log').read_text(errors='replace')
                if 'Started Application in' in content and 'Tomcat started on port ' + str(port) in content:
                    break
                if proc.poll() is not None:
                    raise RuntimeError('Server startup failed; inspect protected log')
                time.sleep(.4)
            else:
                raise RuntimeError('Startup timeout')
            report['hibernate_validate'] = 'PASS'
            stage = 'JDBC_CONNECTIONS'
            targets = sql("SELECT COALESCE(json_agg(DISTINCT datname),'[]'::json) FROM pg_stat_activity WHERE application_name='" + APP + "'")
            assert targets == [TARGET], 'Observed JDBC connections do not match approved target'
            report['observed_connection_targets'] = targets

            def client():
                return urllib.request.build_opener(NoRedirect(), urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

            def request(opener, path, data=None, token=None):
                assert data is None or path == '/api/auth/login', 'Only login POST allowed'
                headers = {'Content-Type': 'application/x-www-form-urlencoded'} if data else {}
                if token:
                    headers['X-CSRF-TOKEN'] = token
                req = urllib.request.Request('http://127.0.0.1:' + str(port) + path,
                    data=urllib.parse.urlencode(data).encode() if data else None, headers=headers)
                try:
                    response = opener.open(req, timeout=10)
                except urllib.error.HTTPError as error:
                    response = error
                with response:
                    body = response.read()
                    status = response.code
                report['http_requests'].append({'step': stage, 'method': 'POST' if data is not None else 'GET',
                                               'path': path, 'actual_http_status': status})
                try:
                    parsed = json.loads(body) if body else None
                except (ValueError, UnicodeError):
                    parsed = None  # No raw body, header, cookie or redirect target saved.
                    report['http_requests'][-1]['response_format'] = 'non-JSON'
                return status, parsed

            def check(name, actual, expected):
                passed = actual == expected
                report['cases'].append({'step': stage, 'case': name, 'actual': safe_value(actual),
                                        'expected': safe_value(expected), 'pass': passed})
                if not passed:
                    raise DiagnosticFailure(f'{stage}: {name}; expected={safe_value(expected)}, actual={safe_value(actual)}')

            guest = client()
            stage = 'ANONYMOUS_ACCESS'
            for path in ('/api/admin/payments', '/api/admin/payments/999999'):
                check('anonymous ' + path, request(guest, path)[0], 401)
            if secrets:
                clients = {}
                for role, (email, secret) in secrets.items():
                    opener = client()
                    stage = role.upper() + '_CSRF'
                    status, csrf = request(opener, '/api/auth/csrf')
                    check('CSRF HTTP status', status, 200)
                    check('CSRF response has nonempty token',
                          isinstance(csrf, dict) and isinstance(csrf.get('token'), str) and bool(csrf['token']), True)
                    stage = role.upper() + '_LOGIN'
                    status, _ = request(opener, '/api/auth/login', {'email': email, 'password': secret}, csrf['token'])
                    # SecurityConfig successHandler really returns 204, failure 401.
                    # 403 can mean rejected CSRF; do not mislabel it as a bad password.
                    check('Login HTTP status', status, 204)
                    clients[role] = opener
                stage = 'CUSTOMER_ACCESS'
                for path in ('/api/admin/payments', '/api/admin/payments/999999'):
                    check('customer ' + path, request(clients['customer'], path)[0], 403)
                stage = 'ADMIN_LIST'
                status, page = request(clients['admin'], '/api/admin/payments?page=0&size=12')
                check('admin list', status, 200)
                stage = 'PAGINATION'
                check('pagination is a JSON object', isinstance(page, dict), True)
                required = {'content', 'totalElements', 'totalPages', 'number', 'size'}
                check('required pagination fields present', required.issubset(page), True)
                check('empty content is an array', isinstance(page.get('content'), list), True)
                check('content length', len(page['content']), 0)
                for field, expected in [('totalElements', 0), ('totalPages', 0), ('number', 0), ('size', 12)]:
                    check(field + ' is integer', type(page.get(field)) is int, True)
                    check(field, page.get(field), expected)
                stage = 'RESPONSE_SAFETY'
                # Current DTO contains exactly these five fields. Do not print an
                # unexpected payload to explain a contract failure.
                check('only allowlisted page fields (no slip data)', set(page) == required, True)
                stage = 'ADMIN_DETAIL'
                check('admin missing payment', request(clients['admin'], '/api/admin/payments/999999')[0], 404)
                stage = 'INVALID_PAGINATION'
                for query in ('page=-1', 'size=0'):
                    check('invalid pagination ' + query, request(clients['admin'], '/api/admin/payments?' + query)[0], 400)
                report['slip_response_check'] = 'PASS for exact empty page envelope; nonempty detail NOT TESTED (no Payment)'
            else:
                report['authenticated_cases'] = 'NOT TESTED: hidden Admin and Customer credentials required'
            report['result'] = 'PARTIAL' if opts.anonymous_only else 'PASS'
    except Exception as error:
        failure = error
        report['result'] = 'FAIL'
        report['failure_type'] = type(error).__name__
        report['failure_step'] = stage
        if isinstance(error, DiagnosticFailure):
            report['failure_detail'] = str(error)  # Only our controlled messages.
        elif isinstance(error, AssertionError):
            # Do not blindly persist str(error): it can contain a response/token.
            report['failure_detail'] = stage + ': local safety assertion failed; inspect this stage in script (values omitted)'
        else:
            report['failure_detail'] = stage + ': operation failed (' + type(error).__name__ + '); raw exception omitted for secrecy'
    finally:
        cleanup_errors = []
        if proc is not None:
            try:
                os.killpg(proc.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            try:
                proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(proc.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                proc.wait(timeout=5)
            report['server_stopped'] = proc.poll() is not None
        # A cleanup verification error must not overwrite the original failure.
        for key, statement in [
            ('remaining_connections', "SELECT count(*) FROM pg_stat_activity WHERE application_name='" + APP + "'"),
            ('payments_after', 'SELECT count(*) FROM payments')]:
            try:
                report[key] = sql(statement)
            except Exception as error:
                report[key] = 'UNKNOWN'
                cleanup_errors.append(key + ': ' + type(error).__name__)
        with socket.socket() as probe:
            report['port_closed'] = probe.connect_ex(('127.0.0.1', port)) != 0
        if cleanup_errors or report.get('server_stopped') is False or not report['port_closed'] or report.get('remaining_connections') != 0:
            report['cleanup_errors'] = cleanup_errors or ['Server shutdown verification incomplete']
            report['result'] = 'FAIL'
            if failure is None:
                failure = RuntimeError('Cleanup verification failed')
        destination = work / 'result.json'
        destination.write_text(json.dumps(report, indent=2))
        destination.chmod(0o600)
        print(json.dumps(report, indent=2))
        print('Evidence:', destination)
    if failure:
        raise SystemExit('Test failed; credentials and session values not printed')


if __name__ == '__main__':
    main()
