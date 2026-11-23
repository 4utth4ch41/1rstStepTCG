# Phase 1.6 — API Contract

วันที่ตรวจ: 23 พฤศจิกายน 2026 · Project: 1srtStepTCG

เอกสารนี้แยก **Current: มีใน source จริง**, **Transitional: contract ระหว่างงานย่อยที่ยืนยันแล้วแต่ยังไม่ implement**, และ **Final Phase 2: contract ปลายทางที่ยืนยันแล้วแต่ยังไม่ implement** อย่างชัดเจน รอบนี้ไม่ได้เปิด Backend หรือทดสอบ HTTP/ฐานข้อมูลใหม่ ไม่ถือว่าการพบ method เท่ากับ runtime ผ่าน

เอกสารร่วม: [Architecture Review](phase-1.6-architecture-review.md), [Phase 2 Plan](phase-2-product-crud-plan.md)

## 1. หลักฐานและขอบเขต

ไฟล์หลักอยู่ใน `backend/src/main/java/com/firststep/tcg/`:

- `AuthController.java`: CSRF/register/me และ dashboard
- `SecurityConfig.java`: login/logout, session authorization และ CSRF
- `AuthRateLimit.java`: จำกัด register/login
- `ApiErrors.java`: exception responses
- `product/AdminProductController.java`: admin GET/POST สินค้า
- `product/ProductController.java`: public GET สินค้า
- `product/ProductImageController.java`: GET รูป
- `product/ProductService.java`: product validation
- `product/ProductImageStorage.java`: file validation/storage

Backend ใช้ `/api`; Angular `frontend/proxy.conf.json` ส่ง `/api/**` ไป `http://127.0.0.1:8080` ระหว่างพัฒนา ไม่มี API version prefix หรือ OpenAPI definition ใน source ที่ตรวจ

## 2. Current — กติกาที่ใช้ร่วมกัน

- Authentication: Spring Security form login + session cookie ไม่ใช่ JWT
- Browser ส่ง cookie แบบ same-origin; ใช้ hostname เดียวกันตลอด
- ขอ `GET /api/auth/csrf` แล้วใช้ response `token` ใน header `X-CSRF-TOKEN` ของ POST
- ขอ token ใหม่หลัง login/logout เพราะ lifecycle ของ session/token อาจเปลี่ยน; `Auth.post()` ปัจจุบันขอทุกครั้ง
- `permitAll` ไม่ได้ปิด CSRF: register/login ยังต้องผ่าน CSRF
- GET ที่ระบุด้านล่างไม่ต้องส่ง CSRF token
- ทุก endpoint ที่ต้อง authentication อาจตอบ 401; role ไม่ผ่านตอบ 403
- request เปลี่ยนข้อมูลที่ token ไม่ผ่านตอบ 403; ไม่รับรองว่า 401 จะเกิดก่อน 403 เพราะผ่าน filter หลายชั้น
- `SecurityConfig` ส่ง 401/403 บางเส้นทางแบบไม่มี response body; อย่ารับรองว่าทุก error เป็น JSON รูปแบบเดียวกัน
- `ApiErrors` จัดการ ResponseStatusException เป็น `{ "message": "..." }`; validation ของ register ใช้ข้อความรวมสำหรับชื่อ/อีเมล/รหัสผ่าน
- malformed JSON/type conversion/unsupported media type เป็น framework errors (ปกติ 400/415) ยังไม่มี handler กำหนด body ให้เป็นมาตรฐานในโปรเจกต์
- register/login รวมกันสูงสุด 15 POST ต่อนาทีต่อ IP ใน process; เกินตอบ 429 พร้อม `Retry-After: 60` และ `{ "message": "ลองหลายครั้งเกินไป กรุณารอ 1 นาที" }`; นับคำขอ ไม่ใช่เฉพาะรหัสผิด
- `Content-Type: application/json` สำหรับ JSON; multipart ให้ browser กำหนด boundary เอง

## 3. Current — Response Shapes

### Profile

```json
{ "email": "<อีเมลของผู้ใช้ที่เข้าสู่ระบบ>", "displayName": "<ชื่อที่แสดง>", "role": "CUSTOMER" }
```

นี่เป็นชื่อ field ตาม DTO ไม่ใช่ข้อมูลบัญชีจริง ไม่ส่ง password/hash/id ของบัญชีใน profile

### Product (ตอนนี้ส่ง Entity ตรง ๆ)

```json
{
  "id": 123,
  "name": "สินค้าตัวอย่างสมมติ",
  "description": null,
  "price": 350.00,
  "stock": 10,
  "active": true,
  "imageUrls": ["/api/product-images/<generated-uuid>.png"]
}
```

ราคาเป็น JSON number จาก BigDecimal ไม่รับรอง trailing zeros; id เป็น Long ฝั่ง Java แต่ Angular ใช้ number ในปัจจุบัน รูปเป็น ordered list, รูปแรกเป็นปก ไม่มี pagination/category/version/audit timestamps

## 4. Current — Endpoint Inventory (ครบทุก explicit mapping)

| Method / URL | Authentication / Authorization | Parameters / Body | Success response | Status / Errors | Validation / CSRF |
|---|---|---|---|---|---|
| GET `/api/auth/csrf` | สาธารณะ | ไม่มี params/body | `{ "token": "<csrf-token>" }` | 200; unexpected errors ยังไม่เป็น contract กลาง | ใช้ token ผูก session; GET ไม่ต้อง CSRF |
| POST `/api/auth/register` | สาธารณะ | JSON `email`, `displayName`, `password` | `{ "message": "สมัครสมาชิกสำเร็จ กรุณาเข้าสู่ระบบ" }` ไม่ login อัตโนมัติ | 201; validation 400; data integrity conflict 409; CSRF 403; rate limit 429; media type 415 | email ไม่ว่าง/@Email/max254; ชื่อไม่ว่าง/max80; password not null/8–20 ตัวอักษร/ไม่เกิน72 UTF-8 bytes; normalize email trim+lowercase, trim ชื่อ; role บังคับ CUSTOMER; ต้อง CSRF |
| POST `/api/auth/login` | สาธารณะ; Spring Security filter | `application/x-www-form-urlencoded`: `email`, `password`; ไม่ใช่ JSON | ไม่มี body; สร้าง/อัปเดต session | 204; credential ไม่ผ่าน 401 `{message}`; CSRF 403; rate limit 429 | UserDetailsService trim/lowercase email; ตรวจ BCrypt; ไม่ใช้กฎความยาว register ซ้ำเป็นตัวตัดสิน login; ต้อง CSRF |
| POST `/api/auth/logout` | Spring Security logout filter; ไม่พบการบังคับ role เฉพาะ | ไม่มี body | ไม่มี body; ล้างสถานะ authentication/session ตาม Spring logout | 204 เมื่อ filter สำเร็จ; CSRF ไม่ผ่าน 403 | ต้อง CSRF; ไม่ควรสรุปว่า guest จะได้401เสมอ เพราะ logout filter อยู่ก่อน authorization |
| GET `/api/auth/me` | ผู้เข้าสู่ระบบทุก role | ไม่มี params/body | Profile | 200; guest/sessionหมดอายุ401; บัญชีหาไม่พบ401 | ค้นตาม authentication name; ไม่ต้อง CSRF |
| GET `/api/admin/dashboard` | ADMIN | ไม่มี params/body | `{ "message": "พื้นที่จัดการร้านสำหรับแอดมิน", "customers": <จำนวน> }` | 200;401/403 | คำนวณ count ทั้งหมดลบจำนวน ADMIN จาก findAll; ไม่ต้อง CSRF |
| GET `/api/customer/dashboard` | CUSTOMER เท่านั้น; ADMIN ไม่ผ่านกฎนี้ | ไม่มี params/body | `{ "message": "ยินดีต้อนรับสู่บัญชีลูกค้า" }` | 200;401/403 | ยังไม่มีข้อมูลคำสั่งซื้อ; ไม่ต้อง CSRF |
| GET `/api/admin/products` | ADMIN | ไม่มี query contract; ไม่มี body | `Product[]` ทั้ง active/inactive | 200 รวม `[]`;401/403 | findAll ไม่มี sort/pagination ที่กำหนด; ไม่ต้อง CSRF |
| POST `/api/admin/products` JSON | ADMIN | JSON ตามหัวข้อ 5 | Product ที่บันทึกพร้อมid | 201;400 validation;401/403;415; unexpected persistence errorอาจ500 | กฎสินค้าใน Service; stock null ตรวจใน Controller; ต้อง CSRF |
| POST `/api/admin/products` multipart | ADMIN | part `product` JSON; part `images` ซ้ำ0–5ไฟล์ | Product พร้อม imageUrls | 201;400 validation/อ่านไฟล์;401/403;413 multipart limit;415 part media type; storage errorบางกรณี500 | ตรวจรูปและสินค้า; ต้อง CSRF |
| GET `/api/products` | สาธารณะ | ไม่มี query/body contract | `Product[]` เฉพาะ active=true รวมสินค้าสต็อก0 | 200 รวม `[]`; unexpected errorsอาจ500 | ไม่ต้อง CSRF; ไม่มี detail API |
| GET `/api/product-images/{filename}` | สาธารณะ | path filename ตามรูปแบบ UUID+jpg/png | bytes JPEG/PNG; `nosniff`, public cache30วัน | 200;404 filenameผิดรูปแบบ/ไฟล์หาย; frameworkอาจ304สำหรับเงื่อนไขcache | ไม่ตรวจ ownership/active; ไม่ต้อง CSRF |

ไม่มี GET `/api/admin/products/{id}`, PUT, DELETE, Category CRUD, cart/order/payment API ณ การตรวจครั้งนี้ การเปิด URL ใน browser ทดสอบได้เฉพาะ GET ไม่ใช่ POST/PUT/DELETE

## 5. Current — Product Request และ Validation

JSON request หรือ JSON part ชื่อ `product`:

```json
{ "name": "สินค้าตัวอย่างสมมติ", "description": "รายละเอียด", "price": "350.00", "stock": 10 }
```

`CreateProductRequest` เป็น record: String name, String description, BigDecimal price, Integer stock ไม่มี Bean Validation annotations; Controller ไม่ใช้ `@Valid` สำหรับ request นี้ ตรวจโดย Service และ stock-null guard เป็นหลัก

| Field | กฎปัจจุบัน |
|---|---|
| name | null/blank ไม่ได้; strip หัวท้ายแล้วไม่เกิน200 |
| description | null ได้; ถ้ามีไม่เกิน5000 |
| price | nullไม่ได้; >=0; <=9,999,999,999.99; ทศนิยมที่มีนัยสำคัญไม่เกิน2 (`350.000` ผ่านได้); รับ JSON number หรือข้อความที่ Jackson แปลงเป็น BigDecimal ได้ |
| stock | ต้องส่ง; Integer ช่วง int; >=0; model ไม่เก็บทศนิยม แต่ยังไม่ยืนยันว่าการรับ JSON ปฏิเสธทศนิยมเสมอ เพราะยังต้องทดสอบ Jackson coercion |
| id / active / imageUrls | ไม่ใช่ request fields; constructor กำหนด active=true; อย่าพึ่งการ reject unknown fields เพราะยังไม่มี explicit contract/config นี้ |

Multipart: `product` ต้องมี Content-Type `application/json`; `images` ไม่บังคับ; ไม่มีรูปใช้ multipart ได้ หรือใช้ JSON เดิมได้ ไม่ส่ง base64 ใน JSON

รูป: สูงสุด5, แต่ละไฟล์ >0 และ <=5×1024×1024 bytes, ตรวจ actual format JPEG/PNG, dimensions >0 และผลคูณ <=20,000,000 pixels; re-encode และใช้ UUID ไม่เชื่อ original filename; request limit26MB/file limit5MB ตาม Spring properties

ไฟล์เก็บ filesystem และ path ใน `product_images`; หากเกิด RuntimeException ระหว่างสร้างสินค้า Controller สั่งลบรูปใหม่ มี cleanup เมื่ออัปโหลดบางรูปแล้วรูปถัดไปผิด แต่ไม่ใช่ atomic transaction ระหว่าง DB กับ filesystem หาก process crash

## 6. Confirmed Phase 2 Contract — ยังไม่ implement

การยืนยันในส่วนนี้เป็นการตัดสินใจด้านเอกสาร ไม่ใช่การอนุมัติเริ่ม Phase 2 หรือ migration

### 6.1 Current / Transitional / Final Response

| Stage | ผู้ส่งข้อมูล / รูปแบบรายการ | Product fields | price | version / category |
|---|---|---|---|---|
| Current | Entity; GET รายการทั้ง admin/public เป็น array | id, name, description, price, stock, active, imageUrls | JSON number | ไม่มีทั้งคู่ |
| P2.1a | DTO และ Unit Test เท่านั้น; Controller ยังส่ง Entity เดิม | ProductResponse กำหนด fields เดียวกับ Current | BigDecimal ฝั่ง Java ซึ่งจะ serialize เป็น JSON number | ไม่มีทั้งคู่; ไม่เติม null หรือเลขจำลอง |
| P2.1b–P2.3 | เปลี่ยน Controller เป็น ProductResponse หลังตรวจ Angular compatibility; GET รายการยัง array | เหมือน Current | JSON number | ไม่มีทั้งคู่ |
| P2.4 | admin GET เป็น ProductPageResponse; public GET ยัง array | ProductResponse เดิมอยู่ใน content | JSON number | ยังไม่มีทั้งคู่ |
| หลัง P2.5 ผ่าน | DTO มี version หลังเตรียมและทดสอบ migration/optimistic locking | fields เดิม + version | JSON number | version เป็นค่าจริงจาก Entity; ไม่มี category |
| Final Phase 2 | CRUD และรูปตาม scope P2.6–P2.8; admin page/public array | id, name, description, price, stock, active, imageUrls, version | JSON number | มี version; ไม่มี category/categoryId ใน request หรือ response |

Category อยู่นอก Phase 2: อนาคตต้องออกแบบ FK, lookup API และ DTO extension ก่อนเพิ่ม field ไม่ส่ง `category:null` เป็น placeholder และไม่รับ categoryId แล้วทิ้งเงียบ ๆ

ProductResponse ของ P2.1a/P2.1b (ข้อมูลสมมติ):

```json
{
  "id": 123,
  "name": "สินค้าตัวอย่างสมมติ",
  "description": null,
  "price": 350.00,
  "stock": 10,
  "active": true,
  "imageUrls": ["/api/product-images/<generated-uuid>.png"]
}
```

Final Phase 2 ProductResponse หลัง P2.5 ผ่าน:

```json
{
  "id": 123,
  "name": "สินค้าตัวอย่างสมมติ",
  "description": null,
  "price": 350.00,
  "stock": 10,
  "active": true,
  "imageUrls": ["/api/product-images/<generated-uuid>.png"],
  "version": 3
}
```

- price คง JSON number ตลอด Phase 2 ไม่รับรอง trailing zeros; Java ใช้ BigDecimal และ Angular Product.price คง number ใช้ pipe แสดงสองตำแหน่ง ไม่ใช้ floating point ตัดสินยอดเงินจริง
- Request ราคาใช้ JSON number ได้ และคงการรับ decimal string เดิมที่ Jackson แปลงเป็น BigDecimal ได้ เพื่อไม่ทำลาย Angular create form ปัจจุบัน; ไม่บังคับเปลี่ยน form.price จาก string เป็น number
- version เป็น Long เริ่ม 0; id/version ฝั่ง Angular ใช้ number ภายใน safe-integer range ตรวจขอบเขตก่อนใช้ หากต้องรองรับค่ามากกว่านั้นให้เปลี่ยน contract แยกภายหลัง
- ห้ามเพิ่ม version ลง Product Entity ก่อน migration พร้อม ให้ทดสอบ migration บน target ที่อนุมัติก่อน แล้วเพิ่ม @Version และรัน validate/optimistic-lock tests; เพิ่ม version ลง response หลังทั้งสองขั้นผ่าน ไม่จำลอง version ใน P2.1

### 6.2 DTO Roles และ Endpoint Contract

- ProductResponse: DTO ส่งออกแยกจาก Entity; P2.1 ไม่มี version/category; version เพิ่มหลัง P2.5
- CreateProductRequest: name/description/price/stock และ active optional default true; ไม่มี client-assigned id/version/categoryId; create แนบรูปได้ตาม flow เดิม
- UpdateProductRequest ใน P2.6: metadata เท่านั้น name/description/price/stock/active/version; ไม่มี images/imageUrls/upload references
- UpdateProductRequest หลัง P2.8: metadata เดิม + images optional สำหรับเปลี่ยนชุดรูปอย่าง explicit; กรณีไม่ส่ง images ให้เก็บรูปและลำดับเดิม เป็นการขยายที่รับ client P2.6 เดิมได้
- ProductPageResponse: กำหนด content/page/size/totalElements/totalPages โดยไม่ serialize Spring Page internals
- Angular ใช้ Product model เดิมต่อ ไม่สร้าง interface ชื่อซ้ำเพื่อแยก admin/public

ทุก admin endpoint ต้อง session ADMIN; GET ไม่ต้อง CSRF; POST/PUT/DELETE ต้อง `X-CSRF-TOKEN`

| Method / URL | Request และ Stage | Success | Errors |
|---|---|---|---|
| GET `/api/admin/products` | ก่อน P2.4 ไม่มี query contract; หลัง P2.4 page=0, size=20 (1–100), sort=`id,desc` allowlist id/name/price/stock, q optionalชื่อ trim<=200, active=true/false/all default all; sort มี id tie-breaker | 200 array ก่อน P2.4; ProductPageResponse หลัง P2.4 | 400 invalid query;401;403;500 |
| GET `/api/admin/products/{id}` | เพิ่ม P2.3; id positive Long | 200 ProductResponse รวม inactive | 400;401;403;404 |
| POST `/api/admin/products` | CreateProductRequest JSON หรือ multipart product+images; การอัปโหลดตอนสร้างมีอยู่แล้วและคงไว้ | 201 ProductResponse; เพิ่ม Location header เมื่อเชื่อม contract ใหม่ | 400;401;403;413;415;500 |
| PUT `/api/admin/products/{id}` | P2.6 JSON metadata เท่านั้น; P2.8 เพิ่ม optional image replacement / multipart | 200 ProductResponse พร้อม version ล่าสุด | 400;401;403;404;409 stale version;415;เพิ่ม413เมื่อรองรับ multipart PUT |
| DELETE `/api/admin/products/{id}?version=3` | P2.7; version nonnegative Long; ไม่มี body | 204; ตั้ง active=false ไม่ลบแถวหรือไฟล์ | 400;401;403;404;409 เมื่อ active และ version เก่า;500 |

DELETE ซ้ำบน inactive คืน 204 ไม่เพิ่ม version อีก แม้ version เก่า แต่ต้องส่ง parameter ที่ชนิดถูกต้องและมีสิทธิ์/CSRF; เปิดคืนผ่าน PUT active=true กับ version ล่าสุด รูปของ inactive ยังเข้า URL เดิมได้ ไม่ใช่ private media

ProductPageResponse หลัง P2.4:

```json
{ "content": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0 }
```

### 6.3 Request Stages และ Image Contract

Create JSON หรือ multipart part `product`:

```json
{ "name": "สินค้าตัวอย่างสมมติ", "description": null, "price": 350.00, "stock": 10, "active": true }
```

Create description optional/null ได้; name/price/stock required; active optional default true; แนบไฟล์ part images ได้ 0–5 รูปและใช้ลำดับไฟล์เป็น gallery ไม่มีไฟล์ใหม่ใช้ JSON ได้

**P2.6 metadata-only PUT:**

```json
{ "name": "ชื่อที่แก้ไข", "description": null, "price": 400.00, "stock": 8, "active": true, "version": 3 }
```

- ต้องมี name/description/price/stock/active/version ครบ; description explicit null ได้แต่ omitted ไม่ได้
- รองรับ application/json เท่านั้น; multipart PUT ยังไม่รองรับใน P2.6 (415)
- ห้ามส่ง images, imageUrls, existingUrl หรือ uploadIndex เพื่อเปลี่ยนรูป (400); service ต้องเก็บรูปเดิมทุก URL ทุกลำดับและไฟล์เดิมไว้
- UI edit แสดง gallery แบบอ่านอย่างเดียว ไม่มีปุ่มเพิ่ม ลบ หรือเรียงรูปใน P2.6; create mode ยังอัปโหลดรูปได้ตามเดิม
- ไม่มี ProductImageReference DTO หรือ image mutation dependency จนถึง P2.8

**P2.8 เพิ่ม image replacement:** metadata-only JSON PUT เดิมยังใช้ได้และเก็บรูปเดิม; หากต้องเปลี่ยนรูปให้ส่ง images อย่าง explicit เช่น:

```json
{
  "name": "ชื่อที่แก้ไข",
  "description": null,
  "price": 400.00,
  "stock": 8,
  "active": true,
  "version": 4,
  "images": [
    { "existingUrl": "/api/product-images/<existing-uuid>.png" },
    { "uploadIndex": 0 }
  ]
}
```

- ตัวอย่างมีไฟล์ใหม่จึงส่งเป็น JSON part product พร้อม repeated multipart parts images; browser กำหนด boundary เอง
- ไม่ส่ง images = เก็บรายการและลำดับเดิม; images:null = 400; images:[] = ขอเอารูปทั้งหมดออก; images array ที่ไม่ว่าง = ชุดรูปใหม่ทั้งชุดตามลำดับ
- แต่ละ reference ต้องมีหนึ่งอย่างเท่านั้น existingUrl หรือ uploadIndex ไม่ซ้ำกัน; existingUrl ต้องอยู่ในสินค้านั้น ไม่รับ URL ภายนอก/รูปของสินค้าอื่น/pathจากclient
- uploadIndex เริ่ม0 อ้างไฟล์ใหม่ครบทุกไฟล์ไม่ซ้ำ; ส่งไฟล์ใหม่แต่ไม่ส่ง images =400; JSON-only update ใช้ existingUrl ได้แต่ uploadIndex โดยไม่มีไฟล์ =400
- รูปที่คงไว้รวมไฟล์ใหม่ไม่เกิน5; รูปแรกเป็นปก; file type/size/dimension policy เดิม
- ตรวจ existence/version/metadata/references ก่อน storage งานหนัก; raceตอนcommit rollback DB และ cleanupไฟล์ใหม่
- ลบไฟล์เก่าที่เอาออกหลัง commit และตรวจไม่มี reference อื่นก่อน; cleanupล้มเหลวหลังcommitให้บันทึกงานแก้ภายหลัง ไม่รายงานเท็จว่าDBไม่สำเร็จ
- DELETE deactivate ไม่เข้ากระบวนการลบรูป; ไม่มี upload/delete image endpoint แยกหรือ hard delete ใน Phase2

### 6.4 Validation และ Description Presence

| Field | กฎ Phase 2 |
|---|---|
| id | positive Long; Angular safe integer |
| name | stripก่อนตรวจ; required/nonblank; <=200 |
| description ใน POST | omitted/null/string<=5000 ได้ คง compatibility เดิม |
| description ใน PUT | ต้องมี key เสมอ; null หรือ string<=5000 ได้; omitted/typeไม่ใช่stringหรือnullตอบ400 |
| price | BigDecimal >=0 และ <=9,999,999,999.99; significant decimals<=2 ตามกฎเดิม; response JSON number; รับ numeric/compatible decimal string |
| stock | required integer0..2,147,483,647; ปฏิเสธ fraction โดย explicit validation/coercion policy |
| active | boolean; create omitได้; updateห้ามomit/null |
| version | update/deleteต้องมี Long>=0; ตรวจ optimistic lock ใน transaction |
| images | P2.6 ห้ามแก้; P2.8 optional explicit replacement ไม่เกิน5 รวมทั้งหมด |
| categoryId | ยังไม่อยู่ใน Phase2 request/response; เพิ่มเมื่อมี category schema/FK/lookup contract ในงานอนาคต |

**Presence validation ที่ต้องทำก่อน deserialize PUT เป็น DTO:** boundary ตรวจ JSON object ว่ามี key description จริง เช่น presence-aware decoder ที่ใช้ JsonNode.has("description") แล้วตรวจว่า value เป็น null หรือ string ก่อนแปลง/validate DTO สำหรับ JSON body และ multipart product part ใช้กฎเดียวกัน

ห้ามใช้ String field ธรรมดาแล้วเดาว่า null แปลว่า omitted และห้ามใช้ @NotNull กับ description เพราะจะปฏิเสธ explicit null ที่อนุญาต ต้องมี tests ต่อไปนี้:

| PUT description input | ผลที่ต้องได้ |
|---|---|
| ไม่มี key description | 400 VALIDATION_ERROR, fieldErrors ชี้ description; ไม่เขียน DB/ไฟล์ |
| `"description": null` | ผ่าน presence validation และบันทึก null ถ้า field อื่นถูกต้อง |
| `"description": ""` | ผ่านและบันทึกข้อความว่าง |
| string <=5000 | ผ่าน |
| string >5000 | 400 พร้อม field error |
| number/boolean/object/array | 400 ไม่ coerce เป็นข้อความ |

Angular edit ต้องส่ง description เป็น null หรือข้อความจริงเสมอ ห้าม undefined เพราะ JSON.stringify จะตัด key ออก ใน P2.8 ใช้ presence tracking แบบเดียวกันแยก omitted images/null/[]

DTO annotationsตรวจโครงสร้างร่วมกับ presence/type validation; serviceบังคับbusiness rules/ownership/version; unknown writable fieldsในproductAPIต้องกำหนดการrejectโดยไม่เปลี่ยนauthเงียบ ๆ

### 6.5 Proposed Error Response

```json
{
  "code": "VALIDATION_ERROR",
  "message": "กรุณาตรวจสอบข้อมูลสินค้า",
  "fieldErrors": [
    { "field": "price", "message": "ราคาต้องไม่ติดลบ" }
  ],
  "traceId": "<request-correlation-id>"
}
```

ไม่ส่ง rejected value ของ password, SQL, stacktrace, absolute path หรือsecret; fieldErrors=[]สำหรับnon-field error และtraceIdใช้ค้นlogที่ไม่เก็บsecret

| Status | Proposed code |
|---|---|
| 400 | VALIDATION_ERROR / MALFORMED_REQUEST / INVALID_IMAGE |
| 401 | UNAUTHENTICATED |
| 403 | FORBIDDEN / CSRF_INVALID |
| 404 | PRODUCT_NOT_FOUND / IMAGE_NOT_FOUND |
| 409 | PRODUCT_VERSION_CONFLICT |
| 413 | UPLOAD_TOO_LARGE |
| 415 | UNSUPPORTED_MEDIA_TYPE |
| 429 | RATE_LIMITED พร้อมRetry-After |
| 500 | INTERNAL_ERROR ข้อความทั่วไป |

ApiErrorsดูแล MVC exceptions; Security entry point/denied handler และrate-limit filterต้องใช้รูปแบบเดียวกันด้วย เพราะ ControllerAdviceไม่ได้ครอบfilterทั้งหมด Frontendเก็บstatus/code/fieldErrorsแทนทิ้งเหลือmessageอย่างเดียว ไม่ retryคำขอเขียนโดยอัตโนมัติ

## 7. Compatibility และ Safety Gates

- P2.1a สร้างเฉพาะ DTO/factory และ pure unit test ไม่เชื่อม Controller ไม่ใช้ Spring Context/PostgreSQL/Flyway
- P2.1b ตรวจ field names, null, JSON number price และ image order กับ Angular Product model/pipe ก่อนเปลี่ยน Controller; schema และ response shape เดิมไม่เปลี่ยน
- P2.4 เปลี่ยน admin list array เป็น page ต้องแก้ service/caller พร้อมกัน; public listยังarray
- P2.5 เตรียมและทดสอบ migrationใหม่ก่อนเพิ่ม version ใน Entity แล้วจึงทดสอบ optimistic locking/validate; เพิ่ม version ใน response หลังผ่าน ห้ามแก้ V1/V2
- P2.6 JSON PUT เปลี่ยน metadata เท่านั้น ไม่แก้รูป; P2.8 จึงเพิ่ม optional image replacement แบบ backward-compatible กับ metadata-only client
- คง JSON POST เดิมและราคา numeric/decimal-string input ที่ใช้งานอยู่; response price ไม่เปลี่ยนเป็น string ใน Phase2
- **ฐานข้อมูลหลัก firststep_tcg ยังไม่ได้ Flyway Baseline และยัง ddl-auto=update**; Flywayปิดในแอปปกติ การเพิ่มEntityfieldหรือเปิดแอปใหม่ชี้mainอาจเปลี่ยนschemaผ่านHibernateได้
- ทุก integration test/migration taskใช้targetที่อนุมัติพร้อมexplicit config ไม่ชี้main; rolloutmainเป็นงานอนุมัติแยก ไม่รวมเอกสารนี้
- Decisions R1–R3 ยืนยันแล้วในเอกสาร แต่ยังไม่มีการเริ่มPhase2หรือเปลี่ยนimplementation
