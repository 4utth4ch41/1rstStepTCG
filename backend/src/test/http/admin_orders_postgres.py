"""Opt-in HTTP integration verification; requires Python bcrypt and existing DB credentials.

Run from project root: python3 backend/src/test/http/admin_orders_postgres.py --run
Only firststep_tcg_orders_test is allowed. Refuses ANY existing business rows.
Retains synthetic data/evidence; reruns intentionally refuse, never reset/delete.
Uses real login/CSRF, product creation, cart and checkout; no payment/cancel API.
"""
import argparse
import http.cookiejar
import json
import os
from pathlib import Path
import re
import secrets
import signal
import subprocess
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

import bcrypt

TARGET = 'firststep_tcg_orders_test'
ROOT = Path(__file__).resolve().parents[4]
TABLES = ('accounts', 'products', 'orders', 'order_items', 'payments',
          'carts', 'cart_items', 'product_images')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run', action='store_true', required=True)
    parser.parse_args()
    password = os.environ.get('DB_PASSWORD', '')
    if not password and (ROOT / '.env').is_file():
        for line in (ROOT / '.env').read_text().splitlines():
            if line.startswith('DB_PASSWORD='):
                password = line[len('DB_PASSWORD='):]
    if not password:
        raise RuntimeError('Existing DB_PASSWORD unavailable')
    env = {k: os.environ[k] for k in ('PATH', 'HOME', 'JAVA_HOME', 'LANG', 'LC_ALL') if k in os.environ}
    db_env = dict(env, PGPASSWORD=password)

    def sql(statement, readonly=True):
        connection_env = dict(db_env, PGOPTIONS=(
            '-c default_transaction_read_only=' + ('on' if readonly else 'off')
            + ' -c statement_timeout=15000 -c lock_timeout=3000'))
        guard = "SELECT 1 / CASE WHEN current_database()='" + TARGET + "' AND current_user='firststep_app' THEN 1 ELSE 0 END;"
        result = subprocess.run(['psql', '-X', '-w', '-qAt', '-h', '127.0.0.1', '-p', '5432',
                                 '-U', 'firststep_app', '-d', TARGET, '-v', 'ON_ERROR_STOP=1'],
                                input=('BEGIN READ ONLY;' if readonly else 'BEGIN;') + guard + statement + ';COMMIT;',
                                env=connection_env, text=True, capture_output=True, timeout=25)
        if result.returncode:
            raise RuntimeError('Target SQL failed; no automatic retry or privilege change')
        lines = result.stdout.strip().splitlines()
        assert lines[0] == '1', 'Target mismatch'
        return '\n'.join(lines[1:])

    def row_counts():
        return {table: int(sql('SELECT count(*) FROM public.' + table)) for table in TABLES}

    assert sql('SELECT current_database()') == TARGET
    assert sql("SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname=current_database()") == 'firststep_app'
    assert not any(row_counts().values()), 'Existing data found; stop without writes'
    work = Path(tempfile.mkdtemp(prefix='firststep-admin-orders-http-'))
    work.chmod(0o700)
    evidence = {'target': TARGET, 'cases': [], 'runtime': {
        'ddl_auto': 'validate', 'flyway': False, 'scheduler': False, 'admin_env_absent': True}}
    log_path = work / 'startup.log'
    proc = None
    failure = None
    try:
        url = 'jdbc:postgresql://127.0.0.1:5432/' + TARGET + '?ApplicationName=firststep-admin-orders-http'
        assert url.split('?')[0].endswith('/' + TARGET)
        args = ['--spring.config.location=classpath:/application.properties',
                '--spring.profiles.active=admin-orders-http', '--spring.datasource.url=' + url,
                '--spring.datasource.username=firststep_app', '--spring.datasource.driver-class-name=org.postgresql.Driver',
                '--spring.jpa.hibernate.ddl-auto=validate', '--spring.flyway.enabled=false',
                '--spring.flyway.baseline-on-migrate=false', '--spring.flyway.clean-disabled=true',
                '--app.orders.expiration-enabled=false', '--server.address=127.0.0.1', '--server.port=0',
                '--app.product-images.directory=' + str(work / 'images'),
                '--app.payment-slips.directory=' + str(work / 'slips')]
        server_env = dict(env, SPRING_DATASOURCE_PASSWORD=password)
        assert 'ADMIN_EMAIL' not in server_env and 'ADMIN_PASSWORD' not in server_env
        assert sql('SELECT current_database()') == TARGET
        with log_path.open('w') as log:
            log_path.chmod(0o600)
            proc = subprocess.Popen(['mvn', '-B', '-ntp', '-DskipTests', 'spring-boot:run',
                                     '-Dspring-boot.run.arguments=' + ' '.join(args)],
                                    cwd=ROOT / 'backend', env=server_env, stdout=log,
                                    stderr=subprocess.STDOUT, start_new_session=True)
            deadline = time.monotonic() + 75
            while time.monotonic() < deadline:
                content = log_path.read_text(errors='replace')
                match = re.search(r'Tomcat started on port (\d+)', content)
                if match and 'Started Application in' in content:
                    port = int(match[1])
                    break
                if proc.poll() is not None:
                    raise RuntimeError('Server startup failed; inspect protected log')
                time.sleep(.4)
            else:
                raise RuntimeError('Server startup timeout')
            evidence['hibernate_validate'] = 'PASS'
            connections = json.loads(sql("SELECT COALESCE(json_agg(datname),'[]'::json) FROM pg_stat_activity WHERE application_name='firststep-admin-orders-http'"))
            assert connections and all(db == TARGET for db in connections)
            evidence['observed_connection_targets'] = sorted(set(connections))
            evidence['port'] = port
            base = 'http://127.0.0.1:' + str(port)

            def client():
                return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

            calls = []
            allowed_posts = {'/api/auth/login', '/api/auth/register', '/api/admin/products',
                             '/api/customer/cart/items', '/api/customer/orders/checkout'}

            def request(opener, path, method='GET', body=None, token=None, form=False):
                assert method == 'GET' or (method == 'POST' and path in allowed_posts), 'Unapproved mutating API'
                if method != 'GET':
                    assert sql('SELECT current_database()') == TARGET
                headers = {}
                data = None
                if body is not None:
                    data = (urllib.parse.urlencode(body) if form else json.dumps(body)).encode()
                    headers['Content-Type'] = 'application/x-www-form-urlencoded' if form else 'application/json'
                if token:
                    headers['X-CSRF-TOKEN'] = token
                req = urllib.request.Request(base + path, data=data, headers=headers, method=method)
                try:
                    response = opener.open(req, timeout=15)
                except urllib.error.HTTPError as error:
                    response = error
                with response:
                    raw = response.read()
                    status = response.code
                calls.append({'method': method, 'path': path, 'status': status})
                return status, json.loads(raw) if raw else None

            def csrf(opener):
                status, data = request(opener, '/api/auth/csrf')
                assert status == 200
                return data['token']

            def check(name, actual, expected):
                evidence['cases'].append({'case': name, 'actual': actual, 'expected': expected, 'pass': actual == expected})
                assert actual == expected, name

            def login(email, secret):
                opener = client()
                status, _ = request(opener, '/api/auth/login', 'POST',
                                    {'email': email, 'password': secret}, csrf(opener), form=True)
                assert status == 204, 'Synthetic login failed'
                return opener

            # Bootstrap only one synthetic admin by parameter-free trusted literals
            # and an ephemeral bcrypt hash, guarded atomically against any preexisting rows.
            admin_secret = secrets.token_hex(9)
            customer_secret = secrets.token_hex(9)
            hashed = bcrypt.hashpw(admin_secret.encode(), bcrypt.gensalt(rounds=12)).decode()
            empty_check = ' OR '.join('(SELECT count(*) FROM public.' + t + ') <> 0' for t in TABLES)
            sql("DO $$ BEGIN IF " + empty_check + " THEN RAISE EXCEPTION 'Existing data'; END IF; END $$;"
                "INSERT INTO public.accounts(email,display_name,password_hash,role) VALUES "
                "('admin-orders@example.test','Synthetic Admin','" + hashed + "','ADMIN')", readonly=False)
            admin = login('admin-orders@example.test', admin_secret)
            guest = client()
            status, _ = request(guest, '/api/auth/register', 'POST', {
                'email': 'customer-orders@example.test', 'displayName': 'Synthetic Customer',
                'password': customer_secret}, csrf(guest))
            assert status == 201, 'Synthetic customer creation failed'
            customer = login('customer-orders@example.test', customer_secret)
            status, product = request(admin, '/api/admin/products', 'POST', {
                'name': 'Synthetic Admin Orders Product', 'description': 'Synthetic integration fixture',
                'price': 99.00, 'stock': 20}, csrf(admin))
            assert status == 201
            status, _ = request(customer, '/api/customer/cart/items', 'POST', {
                'productId': product['id'], 'quantity': 2}, csrf(customer))
            assert status == 200
            status, order = request(customer, '/api/customer/orders/checkout', 'POST', {
                'recipient': 'Synthetic Recipient', 'phone': '0000000000',
                'address': 'Synthetic test address only', 'idempotencyKey': 'admin-orders-http-' + secrets.token_hex(8)}, csrf(customer))
            assert status == 201
            detail_path = '/api/admin/orders/' + str(order['id'])
            for path in ['/api/admin/orders', detail_path]:
                check('anonymous ' + path, request(guest, path)[0], 401)
                check('customer ' + path, request(customer, path)[0], 403)
            status, listing = request(admin, '/api/admin/orders')
            check('admin list', status, 200)
            assert listing['totalElements'] == 1 and listing['content'][0]['id'] == order['id']
            status, detail = request(admin, detail_path)
            check('admin detail', status, 200)
            assert detail['items'][0]['productId'] == product['id']
            assert detail['items'][0]['name'] == product['name']
            assert detail['items'][0]['quantity'] == 2 and detail['items'][0]['unitPrice'] == 99
            assert detail['items'][0]['subtotal'] == 198 and detail['totalPrice'] == 198
            assert detail['totalQuantity'] == 2 and detail['status'] == 'PENDING_PAYMENT'
            check('detail product/quantity/totals', True, True)
            check('admin missing order', request(admin, '/api/admin/orders/9223372036854775807')[0], 404)
            status, page = request(admin, '/api/admin/orders?page=0&size=1')
            check('pagination page0 status', status, 200)
            check('pagination page0 content', (page['number'], page['size'], page['totalElements'], len(page['content'])), (0, 1, 1, 1))
            status, page = request(admin, '/api/admin/orders?page=1&size=1')
            check('pagination page1 empty', (status, page['number'], len(page['content'])), (200, 1, 0))
            evidence['http_calls'] = calls  # No bodies, cookies or secrets persisted.
            assert not any('/payment' in c['path'] or '/cancel' in c['path'] for c in calls)
            assert json.loads(sql('SELECT json_build_object(\'status\',(SELECT status FROM orders LIMIT 1),\'stock\',(SELECT stock FROM products LIMIT 1))')) == {'status': 'PENDING_PAYMENT', 'stock': 18}
            evidence['result'] = 'PASS'
    except Exception as error:
        failure = error
        evidence['result'] = 'FAIL'
        evidence['failure_type'] = type(error).__name__
    finally:
        if proc is not None:
            try:
                os.killpg(proc.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            try:
                proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                os.killpg(proc.pid, signal.SIGKILL)
                proc.wait(timeout=5)
            evidence['server_stopped'] = proc.poll() is not None
        evidence['remaining_server_connections'] = int(sql("SELECT count(*) FROM pg_stat_activity WHERE application_name='firststep-admin-orders-http'"))
        evidence['final_row_counts'] = row_counts()
        report = work / 'result.json'
        report.write_text(json.dumps(evidence, indent=2))
        report.chmod(0o600)
        print(json.dumps(evidence, indent=2))
        print('Evidence:', report)
    if failure:
        raise SystemExit('Test failed; inspect protected evidence. Data retained; do not rerun automatically.')


if __name__ == '__main__':
    main()
