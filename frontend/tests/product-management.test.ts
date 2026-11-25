import '@angular/compiler';
import { ChangeDetectorRef, createEnvironmentInjector, runInInjectionContext } from '@angular/core';
import { afterEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { Auth } from '../src/app/core/auth/auth.service';
import { ProductService } from '../src/app/features/products/product.service';
import { ProductManagementComponent } from '../src/app/features/products/product-management/product-management.component';
import { AdminDashboardComponent } from '../src/app/features/admin/admin-dashboard.component';

const product = { id: 7, name: 'Deck', description: null, price: 350.5, stock: 10, active: true, imageUrls: [] };
const imageUrl = '/api/product-images/00000000-0000-0000-0000-000000000001.png';
const originalFetch = globalThis.fetch;
const originalWindow = globalThis.window;
const originalBitmap = globalThis.createImageBitmap;
const injectors: ReturnType<typeof createEnvironmentInjector>[] = [];
afterEach(() => {
  globalThis.fetch = originalFetch;
  globalThis.window = originalWindow;
  globalThis.createImageBitmap = originalBitmap;
  injectors.splice(0).forEach(injector => injector.destroy());
});

function fixture<T>(Type: new () => T, service: unknown = null): T {
  const injector = createEnvironmentInjector([
    Auth,
    service ? { provide: ProductService, useValue: service } : ProductService,
    { provide: ChangeDetectorRef, useValue: { markForCheck() {} } },
  ], null as never);
  injectors.push(injector);
  return runInInjectionContext(injector, () => new Type());
}

function mockFetch(handler: (path: string, options: RequestInit) => Response | Promise<Response>) {
  globalThis.fetch = ((path: string, options: RequestInit = {}) => Promise.resolve(handler(path, options))) as typeof fetch;
}
function response(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}
function prepare(component: ProductManagementComponent) {
  component.product = { ...product, imageUrls: [] };
  component.name = 'Updated'; component.description = ''; component.price = '350.50'; component.stock = 3;
}
const form = () => ({ invalid: false, control: { markAllAsTouched() {}, markAsPristine() {} } }) as any;
function confirm(answer: boolean) { globalThis.window = { confirm: () => answer } as any; }

test('Admin detail uses existing authenticated request convention', async () => {
  const service = fixture(ProductService);
  mockFetch((path, options) => {
    assert.equal(path, '/api/admin/products/7');
    assert.equal(options.credentials, 'same-origin');
    return response(product);
  });
  assert.deepEqual(await service.getAdminProductById(7), product);
});

for (const method of ['PUT', 'PATCH', 'DELETE'] as const) {
  test(`${method} obtains CSRF and sends session credentials with the correct contract`, async () => {
    const service = fixture(ProductService);
    const calls: string[] = [];
    mockFetch((path, options) => {
      calls.push(path);
      assert.equal(options.credentials, 'same-origin');
      if (path === '/api/auth/csrf') return response({ token: 'mock-csrf' });
      assert.equal(options.method, method);
      assert.equal((options.headers as any)['X-CSRF-TOKEN'], 'mock-csrf');
      if (method === 'PUT') {
        assert.equal(path, '/api/admin/products/7');
        const body = JSON.parse(options.body as string);
        assert.equal(body.description, null);
        assert.equal(typeof body.price, 'number');
      } else if (method === 'PATCH') {
        assert.equal(path, '/api/admin/products/7/status');
        assert.deepEqual(JSON.parse(options.body as string), { active: false });
      } else {
        assert.equal(path, '/api/admin/products/7/images/00000000-0000-0000-0000-000000000001.png');
      }
      return response(product);
    });
    if (method === 'PUT') await service.updateProduct(7, { name: 'Deck', description: null, price: 350.5, stock: 10 });
    if (method === 'PATCH') await service.updateProductStatus(7, false);
    if (method === 'DELETE') await service.removeProductImage(7, imageUrl);
    assert.equal(calls.length, 2);
  });
}

test('Image upload sends repeated images parts and lets browser set multipart boundary', async () => {
  const service = fixture(ProductService);
  mockFetch((path, options) => {
    if (path === '/api/auth/csrf') return response({ token: 'mock-csrf' });
    assert.equal(path, '/api/admin/products/7/images');
    assert.equal(options.method, 'POST');
    assert.equal((options.headers as any)['X-CSRF-TOKEN'], 'mock-csrf');
    assert.equal((options.headers as any)['Content-Type'], undefined);
    assert.equal((options.body as FormData).getAll('images').length, 2);
    return response(product);
  });
  await service.addProductImages(7, [new File(['a'], 'a.png'), new File(['b'], 'b.png')]);
});

test('Unsafe image URL is rejected before any network call', async () => {
  const service = fixture(ProductService);
  mockFetch(() => { throw new Error('Unexpected network request'); });
  for (const url of ['../../secret', '/api/product-images/../secret.png', 'https://example.test/x.png', imageUrl + '?x=1']) {
    await assert.rejects(service.removeProductImage(7, url), /URL/);
  }
});

test('CSRF failure prevents mutation; existing POST convention is preserved', async () => {
  const auth = fixture(Auth);
  let calls = 0;
  mockFetch(path => { calls++; assert.equal(path, '/api/auth/csrf'); return response({ message: 'session expired' }, 403); });
  await assert.rejects(auth.mutate('PUT', '/admin/products/7', '{}'), /session expired/);
  assert.equal(calls, 1);
  mockFetch((path, options) => {
    if (path === '/api/auth/csrf') return response({ token: 'csrf' });
    assert.equal(path, '/api/auth/login');
    assert.equal(options.method, 'POST');
    assert.equal((options.headers as any)['Content-Type'], 'application/x-www-form-urlencoded');
    return new Response(null, { status: 204 });
  });
  await auth.post('/auth/login', new URLSearchParams({ email: 'mock', password: 'mock' }), 'application/x-www-form-urlencoded');
});

test('Edit sends description=null and numeric price, emits response, and blocks duplicate submissions', async () => {
  let resolve!: (value: typeof product) => void;
  let calls = 0;
  const component = fixture(ProductManagementComponent, {
    updateProduct: (_id: number, input: any) => {
      calls++;
      assert.equal(input.description, null); assert.equal(input.price, 350.5);
      return new Promise<typeof product>(done => { resolve = done; });
    },
  });
  prepare(component);
  let emitted: unknown;
  component.updated.subscribe(value => { emitted = value; });
  const pending = component.save(form());
  assert.equal(component.saving, true);
  await component.save(form());
  assert.equal(calls, 1);
  resolve(product);
  await pending;
  assert.deepEqual(emitted, product);
  assert.equal(component.saving, false);
  assert.ok(component.success);
});

test('Edit rejects backend-invalid bounds without network writes', async () => {
  let calls = 0;
  const component = fixture(ProductManagementComponent, { updateProduct() { calls++; } });
  const invalid = [
    { price: '-1' }, { price: '1.001' }, { price: '10000000000' },
    { stock: -1 }, { stock: 1.5 }, { stock: 2147483648 },
    { name: ' ' }, { name: 'a'.repeat(201) }, { description: 'a'.repeat(5001) },
  ];
  for (const values of invalid) {
    prepare(component); Object.assign(component, values);
    await component.save(form()); assert.ok(component.error);
  }
  assert.equal(calls, 0);
});

test('Failed edit keeps entered values and existing product', async () => {
  const component = fixture(ProductManagementComponent, { updateProduct: async () => { throw new Error('save failed'); } });
  prepare(component);
  await component.save(form());
  assert.equal(component.name, 'Updated');
  assert.equal(component.product?.name, 'Deck');
  assert.equal(component.error, 'save failed');
});

test('Deactivate confirmation and failed status request preserve dashboard data', async () => {
  let calls = 0;
  const component = fixture(AdminDashboardComponent, { updateProductStatus: async () => { calls++; throw new Error('status failed'); } });
  component.products = [product];
  confirm(false); await component.toggleStatus(product); assert.equal(calls, 0);
  confirm(true); await component.toggleStatus(product);
  assert.equal(component.products[0].active, true);
  assert.equal(component.actionErrors[7], 'status failed');
  assert.equal(component.busyProducts.size, 0);
});

test('Inactive product remains in dashboard and can be reactivated', async () => {
  const component = fixture(AdminDashboardComponent, { updateProductStatus: async () => product });
  const inactive = { ...product, active: false };
  component.products = [inactive];
  await component.toggleStatus(inactive);
  assert.equal(component.products.length, 1);
  assert.equal(component.products[0].active, true);
});

test('Failed upload and deletion preserve images; delete cancellation sends nothing', async () => {
  let deletes = 0;
  const component = fixture(ProductManagementComponent, {
    addProductImages: async () => { throw new Error('upload failed'); },
    removeProductImage: async () => { deletes++; throw new Error('delete failed'); },
  });
  prepare(component);
  component.product = { ...product, imageUrls: [imageUrl] };
  component.images = [{ file: new File(['x'], 'preview.png'), preview: 'blob:test' }];
  await component.upload();
  assert.equal(component.images.length, 1);
  assert.deepEqual(component.product.imageUrls, [imageUrl]);
  confirm(false); await component.deleteImage(imageUrl); assert.equal(deletes, 0);
  confirm(true); await component.deleteImage(imageUrl);
  assert.equal(deletes, 1); assert.deepEqual(component.product.imageUrls, [imageUrl]);
  assert.equal(component.error, 'delete failed');
});

test('Successful image operations replace imageUrls with returned response', async () => {
  const component = fixture(ProductManagementComponent, {
    addProductImages: async () => ({ ...product, imageUrls: [imageUrl] }),
    removeProductImage: async () => product,
  });
  prepare(component);
  component.images = [{ file: new File(['x'], 'preview.png'), preview: 'blob:test' }];
  await component.upload();
  assert.deepEqual(component.product?.imageUrls, [imageUrl]);
  assert.equal(component.images.length, 0);
  confirm(true); await component.deleteImage(imageUrl);
  assert.deepEqual(component.product?.imageUrls, []);
});

test('Image selection enforces total count, type, size and pixel count before upload', async () => {
  const component = fixture(ProductManagementComponent, {});
  prepare(component);
  const select = async (files: File[]) => component.selectImages({ target: { files, value: 'selected' } } as any);
  component.product = { ...product, imageUrls: Array(5).fill(imageUrl) };
  await select([new File(['x'], 'x.png', { type: 'image/png' })]);
  assert.match(component.error, /5/);
  component.product = product;
  for (const file of [new File(['x'], 'x.gif', { type: 'image/gif' }), new File([], 'x.png', { type: 'image/png' }), new File([new Uint8Array(5242881)], 'x.png', { type: 'image/png' })]) {
    await select([file]); assert.ok(component.error);
  }
  globalThis.createImageBitmap = (async () => ({ width: 5000, height: 5000, close() {} })) as any;
  await select([new File(['x'], 'x.png', { type: 'image/png' })]);
  assert.match(component.error, /20 ล้าน/);
  assert.equal(component.images.length, 0);
});

test('Admin detail failure is retryable and loads current inactive data', async () => {
  let fail = true;
  const component = fixture(ProductManagementComponent, {
    getAdminProductById: async () => {
      if (fail) throw new Error('load failed');
      return { ...product, active: false, price: 999, description: 'Current description' };
    },
  });
  await component.load();
  assert.equal(component.loading, false);
  assert.equal(component.product, null);
  assert.equal(component.error, 'load failed');
  fail = false;
  await component.load();
  assert.equal(component.product?.active, false);
  assert.equal(component.price, '999');
  assert.equal(component.description, 'Current description');
  assert.equal(component.error, '');
});
