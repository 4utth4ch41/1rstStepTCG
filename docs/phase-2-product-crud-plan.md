# Phase 2 — Admin Product CRUD Implementation Plan

วันที่จัดทำ: 23 พฤศจิกายน 2026

**สถานะ: Proposed เท่านั้น — ยังไม่อนุมัติเริ่ม implementation**

อ้างอิง: [Current/Proposed API Contract](phase-1.6-api-contract.md), [Architecture Review](phase-1.6-architecture-review.md)

ผู้ใช้ต้องการเรียนทีละขั้น: ทุกงานจบด้วย compile/test/ลองใช้ตามเกณฑ์ แล้วจึงเดินต่อ ไม่สร้างทุกไฟล์รวดเดียว ไม่เปลี่ยนAuthenticationเป็นJWT และไม่เพิ่มTailwindโดยปริยาย

## 0. ขอบเขตและเงื่อนไขก่อนลงมือ

เป้าหมาย: ADMIN อ่านรายการ/รายละเอียด เพิ่ม แก้ และปิดแสดงสินค้า พร้อมจัดการรูปหลายรูป; CUSTOMER/guest อ่านเฉพาะpubliccatalog

สิ่งที่มีแล้วต้องใช้ต่อ: Product entity/repository/service, admin/publiccontrollers, ProductForm modal, ProductGallery, Angular ProductService/models, authguard/session/CSRF

ไม่รวม: CategoryCRUD, cart, orders, payments, passwordreset, productionmigrationrollout, deployment

### Confirmed Decisions — R1–R3

- DELETE = active=false ไม่ลบแถวหรือไฟล์; เปิดคืนผ่าน PUT และรูป inactive ยังเข้า URL เดิมได้
- price ใน response คง JSON number ตามเดิมตลอด Phase2; Java BigDecimal, Angular Product.price number; ไม่ต้องเปลี่ยน form input ที่เก็บ string อยู่แล้ว
- P2.1 ProductResponse ไม่มี version หรือ category; versionเพิ่มหลัง migration และ optimistic-lock tests ผ่านเท่านั้น; categoryเป็นงานอนาคต
- P2.1a สร้าง DTO/factory + pure Unit Test เท่านั้น ไม่เปลี่ยน Controller ไม่ใช้ Spring Context หรือ PostgreSQL
- P2.1b ตรวจ Angular compatibility ก่อนเปลี่ยน Controller โดยไม่เปลี่ยน response shape
- P2.6 แก้ metadata เท่านั้น ห้ามเพิ่ม/ลบ/เรียงรูปเดิม; create image upload เดิมคงไว้
- P2.8 เริ่มจัดการรูปเดิมและ lifecycle; optional images replacement ขยาย metadata-only PUT โดย omitted images เก็บเดิม
- PUT ต้องมี description key เสมอ แต่ค่า null ได้; ต้องตรวจ presence แยกจาก null และ type validation
- admin listเปลี่ยน array→page ในP2.4; publiclistยังarray

### Database Safety Gate

- ฐานข้อมูลหลัก `firststep_tcg` **ยังไม่ได้ Flyway Baseline** และแอปปกติยังFlywayoff/Hibernateddl-auto=update; ห้ามเริ่มแอปกับmainระหว่างทดสอบentity/migrationใหม่ เพราะHibernateอาจเปลี่ยนschema
- ทุกtaskที่แตะDBใช้targettestที่ผู้ใช้อนุมัติและตรวจชื่อก่อนเสมอ ใช้validateเมื่อมีFlyway
- ห้ามแก้V1/V2ที่ใช้แล้ว ห้ามclean/drop/resetหรือmigrate mainโดยอัตโนมัติ
- migrationใหม่สำหรับversionทดสอบแยก มีbackupและrecoveryplanก่อนลงมือ
- `FlywayRehearsalTest` ปัจจุบันเป็นการresumebaselineแบบมีprecondition ไม่ใช่testที่รันopt-inซ้ำกับstateใดก็ได้ ห้ามเปิดflagเดิมโดยไม่ตรวจstate
- เก็บSQL/schema/history/datafingerprintsก่อนหลังเฉพาะtest ไม่logสมาชิกหรือsecrets

## 1. ลำดับและ Checkpoints

| Task | ขนาดโดยประมาณ | ผลลัพธ์ที่เรียนรู้ |
|---|---|---|
| P2.1a → P2.1b | เล็ก แยกสอง checkpoint | DTO/unit test ก่อน แล้วค่อยเชื่อม Controller โดยคง JSON number price |
| P2.2 | เล็ก–กลาง | Errorcontractและtransportboundary |
| P2.3 | เล็ก | อ่านสินค้ารายตัว/404 |
| P2.4 | กลาง | Pagination/filter/sort |
| P2.5 | กลาง | Versionmigrationบนtestและoptimisticlock |
| P2.6 | กลาง | PUTmetadataและeditmodal |
| P2.7 | เล็ก–กลาง | DELETEแบบdeactivate/restoreactive |
| P2.8 | กลาง–ใหญ่ | Updateรูปอย่างปลอดภัย |
| P2.9 | กลาง | End-to-end integrationและregression |

ไม่กำหนดวันตายตัว ความเร็วขึ้นกับความเข้าใจของผู้ใช้

## P2.1 — Product DTO Boundary (P2.1a → P2.1b)

### P2.1a — DTO + Pure Unit Test เท่านั้น

**Objective:** เรียนรู้การแยก response จาก Entity โดยไม่กระทบ runtime/API/database

**Files to create:**

- `backend/src/main/java/com/firststep/tcg/product/dto/ProductResponse.java`
- `backend/src/test/java/com/firststep/tcg/product/ProductResponseTest.java`

**Files to modify:** ไม่มี Controller, Entity, Angular, Configuration หรือ migration ใน P2.1a

**Backend Tasks:** DTO/factory มี id/name/description/price/stock/active/imageUrls เท่านั้น; price เป็น BigDecimal ซึ่ง serialize เป็น JSON number; copy ordered image list; ไม่มี version/category แม้เป็น null หรือเลขจำลอง

**Frontend Tasks:** ไม่มีการแก้ไข ใช้ Product.price:number เดิม; เพียงอ่าน model/template เพื่อเตรียม checklist ของ P2.1b

**API Contract:** ยัง Current เดิมทั้งหมด เพราะ Controller ยังไม่ใช้ DTO; DTO unit-test schemaตรง Current

**Acceptance Criteria:** testsสร้าง Product objects ในหน่วยความจำ ไม่ใช้ @SpringBootTest, Spring Context, Repository, PostgreSQL หรือ Flyway; ไม่เปิดแอป; ไม่มี API/schema change

**Test Cases:** null description, empty/ordered imageUrls, active/stock, price0/350/350.10; serializer แบบstandaloneยืนยัน price เป็นJSONnumber ไม่ตรวจtrailingzeros; ไม่มีversion/category; copylistไม่เปิดช่องแก้รายการต้นฉบับผ่านDTO

### P2.1b — Compatibility Gate แล้วจึงเชื่อม Controller

**Objective:** เปลี่ยน implementation เป็น DTO โดยคงสัญญาที่ Angular ใช้อยู่

**Files to modify:** `product/AdminProductController.java`, `product/ProductController.java`; tests API ที่เกี่ยวข้อง ส่วน Angularแก้เฉพาะเมื่อพบ incompatibility ที่รายงานก่อน ไม่เปลี่ยนราคาเป็นstring

**Backend Tasks:** ใช้ factoryจากP2.1aในGETpublic/adminและPOST;ไม่เพิ่มversion/categoryหรือเปลี่ยนEntity;ตรวจserialization

**Frontend Tasks:** **ตรวจ compatibility ก่อนเปลี่ยนController**: Product interfaceมีprice:number, requestformprice:stringยังรับได้, DecimalPipeแสดงผล, descriptionnull, imageUrlsarray/order; หากไม่ตรงให้หยุดรายงานก่อนขยายscope

**API Contract:** responsefields/typeเดิม; GETlistยังarrayจนP2.4; POST201เดิม;ไม่มีversion/category

**Acceptance Criteria:** compatibility checklistผ่านก่อนintegration; app/API smokeใช้testtargetแยกเท่านั้น; create→list→shopยังทำงาน ไม่เปิดแอปชี้mainโดยอัตโนมัติ

**Test Cases:** GETadmin/public/POSTresponse DTO, priceเป็นnumber, null description, imageorder, guest/customer/adminpermissions;Angularbuildและbrowser smokeกับtestbackendเมื่อถึงงานนี้

## P2.2 — Error Contract & HTTP Service Boundary

**Objective:** แยกUIออกจากURL/HTTPรายละเอียดและเก็บstatus/codeสำหรับแสดงerrorได้ถูกต้อง

**Files to create:**

- Backend `common/api/ApiErrorResponse.java`, `common/api/FieldErrorResponse.java` ภายใต้packageหลัก
- Frontend `core/http/api-client.service.ts`, `core/http/api-error.model.ts`
- Testsสำหรับerrorresponsesและclientmappingตามtesttoolที่ตกลงใช้ ไม่ติดตั้งtoolใหม่โดยไม่มีงานรองรับ

**Files to modify:**

- `ApiErrors.java`, `SecurityConfig.java`, `AuthRateLimit.java`
- `core/auth/auth.service.ts`, `features/products/product.service.ts`
- `features/auth/login/login.component.ts`, `layouts/store-layout/store-layout.component.ts`

**Backend Tasks:** รวมMVCerrorเป็นcode/message/fieldErrors/traceId; filterhandlersใช้shapeเดียวกัน; malformedJSON400/unsupportedmedia415/storage500; ห้ามใส่rejectedpassword/SQL/pathในresponse

**Frontend Tasks:** ย้ายfetch/CSRFของเดิมไปApiClient ไม่คัดลอกเหลือสองชุด; Authเพิ่มlogin/register/logoutmethodsและใช้ApiClient; ProductServiceใช้ApiClient; รองรับGET/POST/PUT/DELETE; ไม่เพิ่มHttpClientinterceptorถ้ายังใช้fetch; ไม่auto-retryPOST

**API Contract:** Successเดิมไม่เปลี่ยน; errorตามProposedErrorResponse; 204ไม่parseJSON;401clearstate/ไปloginตามflow;403แยกpermissionกับCSRF

**Acceptance Criteria:** componentlogin/logoutไม่รู้encoding/endpoint; CSRFแนบกับทุกunsafe method; guest/publiccatalogยังอ่านได้; status/codeไม่หาย

**Test Cases:** 400fieldvalidation,401empty/currenttransition,403role/CSRF,404,409,413,415,429,500; sessionlogin/logoutหลังtokenrotation; networkfailureไม่อ้างว่ารหัสผิด;ไม่มีbody204

**Boundary:** การแยกAuthServiceฝั่งJavaและdashboardserviceเป็นงานตามArchitectureReview แต่ไม่จำเป็นต้องรวมการย้ายpackageสมาชิกทั้งหมดในtaskนี้

## P2.3 — Admin Product Detail

**Objective:** โหลดสินค้าเดี่ยวเพื่อเตรียมแก้ไข และแสดง404อย่างมีความหมาย

**Files to modify:**

- `product/ProductService.java`, `product/AdminProductController.java`
- `features/products/product.service.ts`

**Files to create:**

- `product/ProductNotFoundException.java` หากใช้exceptionเฉพาะ แทนduplicateResponseStatusในหลายmethod
- testcaseใน `backend/src/test/java/com/firststep/tcg/product/AdminProductCrudIntegrationTest.java` (เพิ่มไฟล์นี้ครั้งเดียวแล้วขยายในtaskถัดไป)

**Backend Tasks:** findByIdหรือthrow404, validatepositiveid; คืนProductResponse; readonlytransaction

**Frontend Tasks:** เพิ่มgetAdminProduct(id) แต่ยังไม่ต้องมีdetailpageใหม่; เตรียมparentโหลดข้อมูลก่อนเปิดedit

**API Contract:** GET `/api/admin/products/{id}` →200/400/401/403/404; รวมinactiveสำหรับADMIN;ไม่ต้องCSRF

**Acceptance Criteria:** idที่มีได้ข้อมูล,ไม่มีได้404,customer/guestเข้าไม่ได้,อ่านไม่เปลี่ยนDB

**Test Cases:** existing/missing/non-numeric/zero/negativeid;inactivevisibletoadmin;CSRFไม่จำเป็นกับGET;DTOformat

## P2.4 — Admin Pagination / Filter / Sort

**Objective:** ไม่โหลดสินค้าทั้งหมดเมื่อข้อมูลเพิ่ม และมีquerycontractคงที่

**Files to create:**

- `product/dto/ProductPageResponse.java`
- `features/products/product-list/product-list.component.ts`, `.html`, `.css` เมื่อUIรายการ+actionsใหญ่ขึ้นจริง

**Files to modify:**

- ProductRepository/ProductService/AdminProductController
- product.model.ts/ProductService Angular
- AdminDashboardComponent TS/HTML

**Backend Tasks:** pageablequeryพร้อมq/active,sortallowlistและidtie-breaker; capsize100; ไม่ส่งSpringPageinternalsเป็นcontract;นับtotalแยกจากactivefilterถูกต้อง

**Frontend Tasks:** statequeryอยู่parent; ProductListรับitems/loading/errorและemitpage/filter/action; เปลี่ยนgetAdminProductsคืนpage; หลังcreateให้reloadpageตามqueryแทนappendจนsortผิด;แยกdashboarderrorจากcatalogerrorเมื่อเหมาะสม

**API Contract:** GETadminqueryและProductPageResponseตามcontract; publicGETยังarray

**Acceptance Criteria:** defaultpage0/size20;prev/nextไม่เกินขอบ;inactivefilterทำงาน;ไม่โยนข้อมูลเก่าทับresponseใหม่เมื่อเปลี่ยนfilterเร็ว

**Test Cases:** empty/first/last/out-of-rangepage;size0/101/invalidsort;ไทยในq;activeall/true/false;stableorderราคาเท่ากัน;requestrace;loaderrorretryไม่ส่งcreateซ้ำ

## P2.5 — Optimistic Lock Prerequisite (Test DB Only)

**Objective:** เตรียมversionก่อนเปิดแก้ไขหลายหน้าพร้อมกัน

**Files to create:**

- `backend/src/main/resources/db/migration/V3__add_product_version.sql` เป็นชื่อเสนอ ต้องตรวจversionล่าสุดก่อนสร้างจริง
- testconfiguration/targetallowlistสำหรับPhase2 หากtestเดิมไม่ตรงstateปัจจุบัน ให้ปรับหรือแยกfixtureตามหน้าที่ ไม่resetฐานข้อมูลที่มีอยู่

**Files to modify:**

- `product/Product.java` เพิ่ม `@Version Long version`
- ProductResponse/Productmodelเพิ่มversionจริง
- CrudIntegrationTestเพิ่มconcurrencycases

**Backend Tasks:** เตรียม migrationเพิ่มversion bigint NOTNULL default0 และทดสอบบนtesttargetก่อน จากนั้นจึงเพิ่ม @Version ลง Entity และทดสอบ Hibernate validate/optimistic locking; **ห้ามเพิ่ม version ลง Entity ก่อน migrationพร้อม**; เพิ่ม version ใน responseหลังmigrationและlockingผ่าน;ไม่ใช้ddl-autoupdateช่วยผ่าน;ไม่แก้V1/V2;ไม่สร้างdb/sudoโดยไม่มีอนุมัติ

**Frontend Tasks:** เก็บversionจากresponse;ไม่ให้ผู้ใช้กรอกเองในUI

**API Contract:** responseมีversion>=0; update/deleteต้องส่งค่าที่อ่านล่าสุด;ห้ามใช้versionที่clientกำหนดเป็นnewstoredversionโดยตรง

**Acceptance Criteria:** migrationสำเร็จบนtestเท่านั้น;Hibernatevalidateผ่าน;ข้อมูล/รูป/sequenceเดิมไม่หาย;mainไม่เปลี่ยน

**Test Cases:** existingrowsรับversion0;newrowversionไม่null;สองtransactionแก้entityเดิมมีหนึ่งอันstale;SQLbaselinehistoryคงเดิม;sourcefingerprintเดิมก่อนหลังไม่เปลี่ยน

**Safety Gate:** ก่อนdeploycodeนี้ให้main ต้องมีแผนmigrationmainที่อนุมัติแยก ไม่เปิดBackendใหม่กับmainที่ยังHibernateddl-autoupdate

## P2.6 — Metadata-only Update & Reuse Modal

**Dependency:** P2.1b/P2.2/P2.3 และ P2.5 ผ่านแล้ว; ไม่พึ่ง ProductImageReference หรือ lifecycle ของ P2.8

**Objective:** ADMIN แก้เฉพาะ name/description/price/stock/active โดยรักษารูปทุก URL ลำดับ และไฟล์ให้เหมือนเดิม

**Files to create:** `product/dto/UpdateProductRequest.java`; presence-aware validation/decoder และ testsเฉพาะPUTเมื่อจำเป็น โดยใช้ boundary เดียวสำหรับการตรวจ JSON presence ก่อนแปลงเป็น DTO

**Files to modify:** AdminProductController/ProductService/Product (metadata update method), ApiErrors, Productmodel/ProductServiceAngular, ProductFormComponent TS/HTML/CSS, AdminDashboard/ProductList, CrudIntegrationTest; หากย้าย CreateProductRequest ไป dto ให้ย้ายของเดิมและแก้ imports ไม่สร้างซ้ำ

**Backend Tasks:** รับ application/json PUT เท่านั้น; ตรวจว่ามี description key ก่อนdeserialize (เช่น JsonNode.has) แล้วตรวจค่าเป็นnullหรือstring; โหลดmanagedentityและตรวจversionในtransaction;แก้เฉพาะmetadata;flushเพื่อพบconflictก่อนresponse;ห้ามแก้imageUrlsหรือเรียกstorage;reject image mutation fields400 และ multipartPUT415

**Frontend Tasks:** reusemodalcreate/edit; GETdetailก่อนedit; priceในresponseยังnumber แปลงเป็นstringเฉพาะช่องกรอกได้; descriptionต้องเป็นnull/stringเสมอไม่ใช่undefined; editแสดงรูปอ่านอย่างเดียว ไม่มีปุ่มเพิ่ม/ลบ/เรียงรูป ส่วนcreateยังแนบรูปได้; output savedและreloadตามfilter

**API Contract:** PUT `/api/admin/products/{id}` JSON {name,description,price,stock,active,version}; metadatafields required; descriptionexplicitnullได้/omittedไม่ได้;ไม่มีimagesในrequest;200 ProductResponseพร้อมversionล่าสุด;400/401/403/404/409/415;CSRFrequired

**Acceptance Criteria:** บันทึกmetadataแล้วrefreshถูก;รูปและลำดับรวมไฟล์เดิมไม่เปลี่ยน;cancel/errorไม่ทำลายข้อมูล;409ไม่overwrite;UIไม่เสนอแก้รูปในedit;inactiveแก้ได้

**Test Cases:** descriptionomitted→400/no writes; explicitnull→ผ่านและเก็บnull; emptystring→ผ่าน; <=5000→ผ่าน; >5000หรือnumber/boolean/object/array→400; blankname,negative/precision/overflowprice,fraction/nullstock,missingactive/version,unknownfields,idnotfound,stale/twoadmins,noCSRF/customerdeny;ส่งimages/imageUrls/references→400;multipartPUT→415;รูป/ลำดับ/filechecksumก่อนหลังตรงกัน

## P2.7 — Deactivate / Reactivate

**Objective:** ปิดสินค้าจากร้านโดยไม่ลบประวัติหรือรูป

**Files to modify:**

- AdminProductController/ProductService/Product
- AngularProductService/ProductList/AdminDashboard
- CrudIntegrationTest

**Backend Tasks:** DELETEsetactivefalseด้วยoptimisticversion;ไม่deleteByIdหรือunlinkรูป; inactiveอยู่แล้ว204แบบno-op;PUTactive=trueเปิดคืน

**Frontend Tasks:** ปุ่มปิดแสดงพร้อมconfirmationบอกว่าไม่ลบถาวร;disableระหว่างส่ง;ไม่ส่งDELETEจากGETnavigation;จัดการ409โดยให้reload;filteractive/inactive

**API Contract:** DELETE `/api/admin/products/{id}?version=<current>` →204;404missing;409active+stale;400invalidversion;401/403;CSRFrequired;เปิดคืนผ่านPUT

**Acceptance Criteria:** mainrecordและรูปยังอยู่;publicGETไม่แสดงinactive;adminยังดูและเปิดคืนได้;DELETEซ้ำไม่เพิ่มversionอีก;ไม่มีharddeleteUI

**Test Cases:** active→inactive,repeatdelete,staleactive,missingid,unauthorized/noCSRF;publiclistกรองจริง;PUTreactivateและข้อมูลเดิมครบ;imageURLยังpublicตามpolicyที่ประกาศ

## P2.8 — Existing Images & File Lifecycle

**Dependency:** P2.6 metadata-only และ version/CSRF/errorcontractผ่านก่อน; **การเปลี่ยนรูปเดิมเริ่มที่งานนี้เท่านั้น**

**Objective:** ขยาย PUT ให้เพิ่ม/ลบ/เรียงรูป โดย metadata-only clientเดิมยังใช้งานได้

**Files to create:** `product/dto/ProductImageReference.java`; cleanupcomponentเมื่อจำเป็นสำหรับafter-commitงานใหญ่ ไม่สร้างlayerซ้ำโดยไม่มีเหตุผล

**Files to modify:** UpdateProductRequestและpresence decoderจากP2.6, ProductService/ProductImageStorage/AdminProductController, ProductFormComponent/Productmodel/AngularProductService, ProductImagesIntegrationTest/CrudIntegrationTest; ProductResponseยังใช้imageUrlsเดิมไม่ต้องเพิ่มcategoryหรือเปลี่ยนprice

**Backend Tasks:** เพิ่ม optionalimages: omittedเก็บเดิม/null400/[]เอาออกทั้งหมด/arrayแทนทั้งชุด; descriptionยังrequired-key+nullableเหมือนP2.6; referenceone-ofexistingUrl/uploadIndex,ownership,ลำดับและindexไม่ซ้ำ ใช้ไฟล์ใหม่ครบ;รวม<=5;transactionและstorageจัดลำดับปลอดภัย;newfilecleanupเมื่อDBfailและoldfilecleanupหลังcommitเท่านั้น;DELETEยังไม่ลบรูป

**Frontend Tasks:** เปิดปุ่มเพิ่ม/ลบ/เรียงรูปเฉพาะเมื่อP2.8พร้อม;แยกexistingURLกับFileใหม่;metadata-onlyไม่ส่งimagesเพื่อเก็บรูปเดิม หรือส่งreplacementexplicitเมื่อแก้รูป;ส่งdescriptionnull/stringทุกครั้ง;revokeเฉพาะobjectURLที่สร้างเอง;ไม่auto-retryเมื่อnetworkขาดหลังcommit

**API Contract:** PUTรับJSON metadata-onlyเดิมและเพิ่มJSONexisting-image replacement / multipartproduct+images; omittedimagesเก็บเดิม;ส่งfilesแต่ไม่ส่งimages400;uploadIndexโดยไม่มีfile400;400/413/415ตามสาเหตุ;CSRFrequired

**Acceptance Criteria:** metadata-onlyP2.6ยังทำงานโดยรูปไม่เปลี่ยน;replacementเรียงgallery/ปกถูก;DBfailไม่ทำรูปเก่าหาย;cross-productreferenceถูกปฏิเสธ;cleanupfailหลังcommitไม่ทำให้responseอ้างว่าDBล้มเหลว

**Test Cases:** omittedimagesretain/nullreject/[]removeall, retain/remove/add/reorder/coverchange,combined6images,cross-product/pathtraversal,fake/corrupt/oversize/20MP,duplicateindex/unusedfile; descriptionomitted400/explicitnullผ่านทั้งJSONและmultipartproductpart;storagefailure/commitconflict/aftercommitcleanupfailure;URLรูปinactiveยังใช้ได้

## P2.9 — Integration, Regression & Documentation

**Objective:** ยืนยันเส้นทางCRUDครบโดยไม่กระทบระบบสมาชิกหรือฐานข้อมูลหลัก

**Files to modify:**

- CrudIntegrationTest/ProductImagesIntegrationTest/AuthIntegrationTestเฉพาะcontractเปลี่ยน
- เอกสารAPIสองฝั่งในdocsหลังimplementationจริง
- UItestsในตำแหน่งที่เลือกใช้ตามเครื่องมือที่มี;ไม่ใส่testcredentialsจริงในrepo

**Backend Tasks:** รันH2testsเดิมและPostgreSQLCRUDtestsแยก;ยืนยันSQLmigration/constraints/versionกับtestschemaจริง;อ่านmainเฉพาะตรวจfingerprintถ้าได้รับอนุญาต

**Frontend Tasks:** build; browserทดสอบadmincreate/detail/update/deactivate/reactivate,validation/conflict/sessionexpiry,mobilemodal,keyboardfocus;guestpublicgallery

**API Contract:** ยืนยันCurrentใหม่ตรงProposedที่ทำเสร็จจริง;หากscopeไม่ครบให้ระบุdeferred ไม่เขียนimplementedเพราะมีไฟล์

**Acceptance Criteria:** buildผ่าน,securitytestsผ่าน,testsไม่ชี้main,ไม่มีrealuserdataในlogs/screenshots,ไม่มีbackupถูกtrackGit,ไม่มีmigrationแก้ของเดิม

**Test Cases:** regressionregister/login/logout/roles/CSRF;GETไม่ต้องtoken;multipartPUT;204emptybody;404/409errors;two-tabsconcurrency;cancel/dirty/ESC;imagespersistafterrefresh;inactivepublichidden;paginationaftercreate/update/delete

## 2. Dependency Check

```text
P2.1a (pure DTO/unit test) → P2.1b (Angular compatibility gate → Controller)
    → P2.2 (errors/transport) → P2.3 (detail) → P2.4 (pagination)
    → P2.5 (test migration ready → Entity @Version → locking/validate → response version)
    → P2.6 (metadata-only + description presence; no image mutation)
    → P2.7 (deactivate; keep rows/files)
    → P2.8 (image references + lifecycle; metadata-only compatibility)
    → P2.9 (regression)
```

ไม่มีงานในP2.6ต้องใช้classหรือลบไฟล์ที่รอP2.8; descriptionpresenceทดสอบตั้งแต่P2.6และใช้ซ้ำในmultipartเมื่อP2.8;ไม่รวมcategoryในPhase2DTO

## 3. File Change Map (ข้อเสนอ ไม่ใช่ไฟล์ที่สร้างใน Phase1.6)

| พื้นที่ | ใช้ต่อ/แก้เดิม | สร้างใหม่เมื่อถึงtask |
|---|---|---|
| Backend products | Product,ProductService,ProductRepository,controllers,CreateProductRequest | ProductResponse,ProductPageResponse,UpdateProductRequest,ProductImageReference |
| Backend errors | ApiErrors,securityhandlers,AuthRateLimit | ApiErrorResponse,FieldErrorResponse |
| Database | ไม่แก้V1/V2 | migrationversionถัดไปสำหรับproductversionภายใต้testgate |
| Angular HTTP/auth | Authเดิม/guardเดิม,login/layoutcallers | ApiClient,ApiErrormodel |
| Angular products | Productmodel/service/form/galleryและdashboardเดิม | ProductListเมื่อactions/paginationต้องแยก |
| Tests | เพิ่มcasesในintegrationtestsที่มี | CrudIntegrationTest และtargetconfigที่ปลอดภัย |

ไม่ต้องสร้างProductEntityตัวที่สอง,Productserviceซ้ำ,Authserviceชื่อใหม่คู่กับของเดิม หรือแยกImageRepositoryเมื่อยังใช้ElementCollection

## 4. Definition of Done ของ Phase 2

- APIที่ตกลงทำมีcontractและresponseตรงทั้งAngular/Java
- ADMINทำCRUDตามactivepolicyได้;guest/customerเขียนไม่ได้
- requestเปลี่ยนข้อมูลทุกmethodตรวจCSRF;401/403/409แสดงและจัดการได้
- ไม่ใช้floatingpointตัดสินราคา;serverตรวจinputทุกครั้ง
- concurrencyไม่lostupdate;รูปมีownership/lifecycleที่ทดสอบแล้ว
- testDBและmainแยกชัด ไม่มีการนำmigrationไปmainโดยไม่ได้อนุมัติ
- ทุกtaskจบด้วยหลักฐานทดสอบและคำอธิบายให้ผู้ใช้เข้าใจก่อนเดินต่อ

## 5. คำศัพท์สำหรับผู้เริ่มต้น

- **DTO:** รูปข้อมูลที่ใช้รับ/ส่งAPI แยกจากEntityที่ผูกฐานข้อมูล
- **Contract:** ข้อตกลงURL,method,fields,statuscodesที่clientและserverต้องเข้าใจตรงกัน
- **Optimistic lock:** ส่งversionที่อ่านมา หากคนอื่นแก้ไปก่อนให้แจ้งconflict แทนเขียนทับเงียบ ๆ
- **Deactivate:** เก็บแถวเดิมไว้แต่ตั้งactive=false;ไม่ใช่ลบไฟล์หรือประวัติ
- **Acceptance criteria:** สิ่งที่ต้องตรวจให้ผ่านก่อนถือว่างานย่อยเสร็จ
- **Migration:** SQLเปลี่ยนschemaที่มีversion ต้องทดสอบกับtargetที่อนุญาตก่อนใช้จริง
