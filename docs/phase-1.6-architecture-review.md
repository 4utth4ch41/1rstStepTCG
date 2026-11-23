# Phase 1.6 — Architecture Review

วันที่ตรวจ: 23 พฤศจิกายน 2026

ขอบเขต: อ่าน source/config/test evidence ที่มีอยู่ และเขียนเอกสารใน docs เท่านั้น ไม่แก้ source, configuration, migration SQL หรือข้อมูล ไม่รัน Backend/build/tests/database queries ในรอบนี้

เอกสารร่วม: [API Contract](phase-1.6-api-contract.md), [Phase 2 Product CRUD Plan](phase-2-product-crud-plan.md)

## 1. สถานะ Stack ตามหลักฐานจริง

| หัวข้อ | สิ่งที่ตรวจพบ |
|---|---|
| Frontend | Angular22, TypeScript6, standalone components, lazy routes |
| CSS | CSS ที่เขียนเองใน styles.css และ component CSS; **ยังไม่พบ Tailwind dependency, config หรือ directives** ไม่ถือว่า Tailwind ใช้งานแล้วตาม stack ที่ระบุ |
| Backend | Spring Boot3.5.16, Java target21 |
| Database | PostgreSQL driver พร้อม profile postgres และ H2 สำหรับ test/explicit fallback |
| Flyway | core+database-postgresql dependency ใช้ version management; V1/V2มีแล้ว |
| Flyway rollout | หลักฐาน Phase1.5 บน test targets PASS; แอปปกติยัง flyway.enabled=false, baseline-on-migrate=false, clean-disabled=true และ ddl-auto=update |
| Authentication | Session Cookie + CSRF + BCrypt cost12; ไม่พบ JWT |

หลักฐานก่อนหน้า `backend/target/flyway-phase-1.5-resume-report.json` ระบุ Backend tests13ผ่าน และ opt-in rehearsal1ผ่าน แยกจาก audit รอบนี้ที่ไม่ได้รันใหม่ ไฟล์ในtargetอาจถูกล้างด้วยclean จึงไม่ใช่แหล่งเก็บเอกสารระยะยาว

## 2. Backend Package และหน้าที่ทุก Class

```text
com.firststep.tcg
├── Application
├── Account / Accounts
├── AuthController
├── SecurityConfig / AuthRateLimit / AdminBootstrap
├── ApiErrors
└── product
    ├── Product / ProductRepository
    ├── CreateProductRequest
    ├── ProductService
    ├── AdminProductController / ProductController
    └── ProductImageStorage / ProductImageController
```

| Class | Layer/หน้าที่ปัจจุบัน | ข้อสังเกต |
|---|---|---|
| Application | Spring Boot entrypoint/component scan | ไม่มีธุรกิจในmain |
| Account | Entity accounts; emailunique, roleString, hash | fields package-private; ห้ามส่งEntityนี้ตรงออกAPI |
| Accounts | JpaRepository<Account,Long>; findByEmail | ชื่อไม่ลงท้ายRepositoryแต่หน้าที่ชัด ไม่จำเป็นต้องrenameระหว่างCRUDสินค้า |
| AuthController | CSRF/register/me/admin/customerdashboard | รวมหลายfeatureและเรียกrepository/hashตรง |
| Registration / Profile | nested DTO recordsในAuthController | registrationมีBean ValidationและredactedtoString; profileไม่ส่งhash |
| SecurityConfig | FilterChain, UserDetailsService, PasswordEncoder | login/logoutอยู่filtersไม่ใช่controller methods |
| AuthRateLimit | Filter จำกัดlogin/registerตามIP | in-memory ต่อprocess; ไม่แชร์cluster |
| AdminBootstrap | startupสร้างADMINผ่านenvironment | ถ้ามีADMINเดิมไม่resetรหัส; ไม่ต้องใช้ในrehearsal |
| ApiErrors | ControllerAdvice แปลงบางMVCerrors | validationmessageผูกกับสมาชิก ยังไม่เป็นerrorcontractกลาง |
| Product | Entity products+ordered imageUrls | ไม่มีcategory/version/update/deactivate methods |
| ProductRepository | JpaRepository<Product,Long>, findByActiveTrue | ยังfindAll/unpaged |
| CreateProductRequest | requestDTO(name,description,price,stock) | ยังไม่มีannotations; stockIntegerรับnull |
| ProductService | query/validate/createสินค้า; transaction | businessvalidationอยู่ถูกชั้น; ยังไม่มีdetail/update/delete |
| AdminProductController | ADMIN GET/POST ทั้งJSONและmultipart | ยังรับผิดชอบstorage+DBorchestration/cleanup |
| ProductController | publicGET activeสินค้า | คืนEntityโดยตรง |
| ProductImageStorage | ตรวจไฟล์,re-encode,store/load/delete | เป็นstorage/infrastructure serviceในfeatureproduct; localfilesystem |
| ProductImageController | อ่านresourceตอบรูป/cache | รูปpublicไม่ตรวจactiveหรือownership |

### Dependency Flow ปัจจุบัน

```mermaid
flowchart TD
  R[HTTP request] --> S[Security filters: session / CSRF / role]
  S --> AC[AuthController]
  AC --> AR[Accounts repository]
  AC --> PE[PasswordEncoder]
  S --> PC[AdminProductController / ProductController]
  PC --> PS[ProductService]
  PS --> PR[ProductRepository]
  PC --> IS[ProductImageStorage]
  S --> IC[ProductImageController]
  IC --> IS
  AR --> DB[(PostgreSQL)]
  PR --> DB
  IS --> FS[(Image filesystem)]
```

รูปไฟล์กับDBเป็นคนละระบบ ไม่มี distributed transaction; cleanupปัจจุบันช่วยกรณีexceptionแต่ไม่ครอบprocesscrash

### ความสัมพันธ์ข้อมูลปัจจุบัน

- Accounts↔Account, ProductRepository↔Product: RepositorygenericตรงกับEntityและLongid
- Product↔product_images: @ElementCollection EAGER, product_id FK, positionเรียงรูป, compositePK ไม่ใช่ImageEntity จึงไม่ต้องสร้างImageRepositoryโดยไม่มีความจำเป็น
- ยังไม่มีrelationระหว่างAccountกับProduct เพราะเป็นร้านเดียว ไม่ต้องเพิ่มownerบัญชีให้สินค้าเพียงเพื่อให้มีFK
- Flyway V2เพิ่มCHECK4ข้อบนฐานข้อมูลทดสอบแล้วเท่านั้น ไม่สรุปว่ามีในmainซึ่งยังไม่ได้rollout

## 3. Backend Findings ก่อน Phase 2

| Priority | Finding / Evidence | แนวทางที่เสนอ |
|---|---|---|
| P1 | AuthController:60–68 สมัคร/normalize/hash/saveอยู่controller | แยกAuthServiceในงานแยก; ไม่ต้องรื้อauthเพื่อเริ่มProductDTO |
| P1 | AdminProductController:52–60 upload/create/cleanupอยู่controller | ให้ProductServiceเป็นorchestrationที่validateก่อนstoreไฟล์และใช้transactionboundaryชัด |
| P1 | AdminProductController:30/36 และProductController:13 คืนProductEntity | เพิ่มProductResponse/mapper; ไม่สร้างEntityคู่ขนาน |
| P1 | ProductService:21–26 findAll/findByActiveTrue ไม่pagination | adminใช้Pageable+sortallowlist; publicpaginationแยกtask |
| P1 | Productไม่มีversion | concurrencyเสี่ยงlostupdate; เตรียมและทดสอบmigrationใหม่บนtestก่อนเพิ่มEntity @Version แล้วทดสอบlocking/validateก่อนใช้PUT;ห้ามแก้V1/V2 |
| P1 | ApiErrors:9–19 / SecurityConfig:31–32 รูปแบบerrorไม่สม่ำเสมอ | กำหนดcode/message/fieldErrors/traceIdร่วมMVCและfilters |
| P1 ก่อนใช้ DB migration จริง | application.properties:5–8 Flywayoffแต่Hibernatestillupdate | Phase2migrationทดสอบแยก ห้ามคิดว่าการเพิ่มSQLทำให้mainมีcolumnแล้ว; rolloutmainต้องอนุมัติแยก |
| P2 | AuthController:81 count()-findAll().filterADMIN | ใช้countByRole(CUSTOMER)ในrepositoryและdashboardservice |
| P2 | Product:42 EAGERcollectionทุกquery | เสี่ยงextraquery/โหลดรูปมาก; วัดquery count, batch/fetch/DTOprojectionตามจริง ไม่เปลี่ยนLAZYโดยไม่ตรวจserialization |
| P2 | ProductImageStorage:68–73 บางIOExceptionจัดเป็น400รวมdecodeกับwriteerror | แยกinvalidimage400กับstorage500; logรายละเอียดภายในแบบไม่รั่วpath/secret |
| P2 | ProductImageStorage filesystemไม่มี quota/cleanupjob | จำกัดทรัพยากรและbackupคู่DB;ออกแบบafter-commit cleanupเมื่อupdateรูป |
| P2 | Rule/namepriceการvalidateมีทั้งUIและservice | UIช่วยผู้ใช้แต่serverเป็นหลัก;เพิ่มDTOvalidationโดยไม่ลบserviceinvariants |
| P3 | Account/auth/securityอยู่rootแต่productแยกfeature | จัดfeaturepackageแบบค่อยเป็นค่อยไป ห้ามย้ายทั้งหมดพร้อมCRUD |

ตำแหน่งอ้างอิงเป็นชื่อไฟล์ภายใต้ `backend/src/main/java/com/firststep/tcg/` และบรรทัดที่ตรวจในรอบนี้

## 4. Frontend Folder และ Component Responsibilities

```text
frontend/src/
├── main.ts
├── styles.css
└── app/
    ├── app.component.ts / .html
    ├── app.config.ts / app.routes.ts
    ├── core/auth/
    │   ├── auth.service.ts / auth.guard.ts / profile.model.ts
    ├── layouts/store-layout/
    └── features/
        ├── auth/login/
        ├── admin/admin-dashboard.component.*
        ├── customer/customer-dashboard.component.*
        ├── shop/shop.component.*
        └── products/
            ├── product.model.ts / product.service.ts
            ├── product-form/
            └── product-gallery/
```

| Component | หน้าที่จริง |
|---|---|
| AppComponent | root router-outlet |
| LoginComponent | สลับregister/login, formstate, passwordconfirmation,เรียกauth helperและnavigate |
| StoreLayoutComponent | header/footer/logout, router-outletของshop/dashboard |
| AdminDashboardComponent | โหลดสมาชิก+สินค้า, แสดงcards/modal,รับcreatedeventแล้วappendสินค้า |
| CustomerDashboardComponent | ตรวจโหลดข้อความdashboardบัญชี ไม่มีordersจริง |
| ShopComponent | publicproducts,โหลดprofileแยกอิสระ,แสดงgallery |
| ProductFormComponent | native dialog,dirtyconfirm,NgForm,imagepreviews,submitcreate,outputcreated,cleanupobjectURLs |
| ProductGalleryComponent | inputsimages/name,signalselectedIndex,กดรูปย่อเปลี่ยนภาพ |

Routes: `/login` public, `/shop` public, `/admin` roleADMIN, `/dashboard` roleCUSTOMER; ทุกpage lazyload, shellใช้ร่วมกัน; root/unknownไปlogin `authGuard` refreshprofileและredirectข้ามrole แต่serverเป็นผู้บังคับสิทธิ์สุดท้าย

### Services / Models / Guard / Interceptor

- `Auth`: user signal, fetchrequest,CSRFPOST,refreshprofileและdestination
- `ProductService`: getPublicProducts/getAdminProducts/createProduct; สร้างFormData
- Models: Profile, Product, CreateProductInput; SelectedImageเป็นlocaltypeในform
- Guard: authGuard เพียงตัวเดียว
- **ไม่พบ interceptor** และไม่พบ provideHttpClient ในapp.config; HTTPใช้fetchจึงไม่มีAngularHttpClientinterceptorที่ทำงานอยู่
- ไม่พบstate libraryหรือglobalstoreเพิ่มเติม ไม่จำเป็นต้องเพิ่มNgRxสำหรับCRUDขนาดนี้

### API Calls อยู่ที่ใด

| Layer / File | การเรียก |
|---|---|
| core/auth/auth.service.ts:11,43 | จุดที่fetchจริงทั้งหมด |
| features/products/product.service.ts:15–28 | productendpointและFormData |
| features/auth/login/login.component.ts:50,62 | componentระบุregister/loginendpointผ่านAuth.post |
| layouts/store-layout/store-layout.component.ts:23 | componentระบุlogoutendpoint |
| features/admin/admin-dashboard.component.ts:28 | componentระบุadmindashboardendpoint |
| features/customer/customer-dashboard.component.ts:18 | componentระบุcustomerdashboardendpoint |

สรุป: ไม่พบfetchตรงในcomponent แต่บางcomponentยังรู้endpointและtransportdetail จึงควรย้ายเป็นmethodของservice ไม่จำเป็นต้องเปลี่ยนfetchเป็นHttpClientเพื่อให้ผ่านarchitecture

### State Management ปัจจุบัน

- Auth.user เป็นroot-provided signal ใช้ร่วมกัน
- loading/error/saving/formfields/productsเป็นcomponentlocalstate ปรับผ่านevent/async
- ProductForm.createdส่งProductขึ้นparent; parentappendarrayด้วยspread ไม่refetchทั้งหมด
- GalleryselectedIndexเป็นsignalเฉพาะcomponent
- ใช้ChangeDetectorRef.markForCheckหลังasyncหลายจุด; ไม่เปลี่ยนเป็นOnPushทุกตัวโดยไม่มีการทดสอบ
- guardเรียกrefreshและshopเรียกrefreshแยก อาจมีคำขอprofileซ้ำ
- HTTPhelperโยนError(message)ทิ้งstatus/code ทำให้UIแยกsessionหมดอายุ/staleversion/validationลำบาก
- ไม่มีcache/storeของรายการสินค้า เมื่อpageหรือfilterมีขึ้นควรให้parentรับผิดชอบreloadตามquery ไม่appendทุกกรณีจนsort/filterเพี้ยน

## 5. Proposed Frontend Separation สำหรับ Phase 2

คงfolderfeatureproductsและcomponentsเดิม:

1. เพิ่ม `core/http/api-client.service.ts` และ `api-error.model.ts`; ย้ายtransport/CSRFจากAuth ใช้fetchต่อก่อน จึงไม่ต้องติดตั้งdependencyหรือสร้างinterceptorที่ไม่ถูกใช้
2. Authคงuserstateและเพิ่มlogin/register/logout methods; ProductServiceพึ่งApiClientไม่พึ่งAuth
3. ปรับProductmodelเดิมเพื่อเพิ่มrequest/response/page/image references ห้ามสร้างProductinterfaceซ้ำในadminfolder
4. P2.6ใช้ProductFormเดิมสำหรับmetadata-onlyeditและgalleryอ่านอย่างเดียว ห้ามเพิ่ม/ลบ/เรียงรูปในeditจนP2.8;createยังอัปโหลดรูปได้ ใช้initialProduct/outputsavedและให้parentreloadรายการ
5. แยกProductListComponentเมื่อเพิ่มpagination/actionsจริง ไม่แยกทุกlabel/inputเป็นcomponent
6. Dashboardคงสมาชิก/summary; จัดproductareaผ่านProductList/Formก่อน ยังไม่ต้องเพิ่มroutepageแยกจนฟีเจอร์ใหญ่
7. ใช้galleryเดิมสำหรับแสดงรูป ไม่ทำgalleryใหม่ในedit/detail
8. CSSยังใช้ของเดิม; การนำTailwindมาใช้เป็นงานแยกที่ต้องตกลง ไม่เพิ่มระหว่างAPIrefactor

## 6. Security Review

| ด้าน | Current evidence | ก่อนPhase2/production |
|---|---|---|
| Session | Springformlogin, HttpOnly,SameSiteLax,timeout30m | Securecookiedefaultfalseเหมาะlocal; HTTPSdeploymentต้องsecure; sessionหลายinstanceยังไม่จัดการ |
| CSRF | HttpSessionCsrfTokenRepository + X-CSRF-TOKEN,frontendขอtokenก่อนPOST | ขยายPUT/DELETEผ่านhelperเดียว;ห้ามdisableCSRFเพราะmultipart;ไม่ใส่tokenในURL/log |
| Authorization | /api/admin/** ADMIN, /api/customer/** CUSTOMER | เพิ่มdetail/update/deleteภายใต้adminpath;testด้วยcustomerและguestทุกmethod |
| Role state | authoritiesสร้างตอนlogin, /meอ่านDBใหม่ | เปลี่ยนroleในDBไม่รับรองsessionauthoritiesเปลี่ยนทันที;นโยบายrevocationอยู่นอกCRUDนี้ |
| Password | BCrypt12,register8–20chars/max72bytes | คงระบบเดิม ไม่เปลี่ยนpolicy/JWTในCRUDaudit;ตรวจreset/emailverificationก่อนเปิดร้านจริง |
| Input | registerBeanValidation,productservicechecks | DTOและJSONtypevalidationให้ชัด;id/stock/version/categoryrefต้องservercheck |
| Errors | custommessageบางกรณี;401/403bodyว่างได้ | unifyerrorไม่ส่งpassword/rejectedvalue/SQL/path/stacktrace |
| Upload | actualJPEG/PNG,5MB,5files,20MP,re-encodeUUID | updateต้องตรวจexistingURLเป็นของสินค้านั้น;quota/cleanup/timeout;HTTPmultipartlimitจริงยังควรมีintegrationtest |
| Image visibility | UUIDpathregex,resourcecontenttype,nosniff,publiccache30d | active=falseไม่ใช่accesscontrolรูป;แจ้งนโยบายชัด;หากต้องprivateต้องออกแบบใหม่ |
| Rate limit | in-memory15POST/min/IPสำหรับauth | reverseproxy/หลายinstanceยังต้องออกแบบ;ไม่มีupload-specificrate limit |
| Stored content | descriptionแสดงผ่านAngularinterpolation | คงtextอย่าใช้unsafeinnerHTML;ไม่รับarbitraryURLหรือserver-fetchofficialimage |

ไม่พบSQLที่ประกอบจากsearchinputในปัจจุบัน; repositoryqueryมาจากJPA แต่sort/filterใหม่ต้องใช้allowlistและparameterbinding

## 7. Proposed Dependency Flow

```mermaid
flowchart LR
  UI[Angular Component: local UI state] --> FE[ProductService: DTO / endpoint]
  FE --> HTTP[ApiClient: cookie / CSRF / errors]
  HTTP --> SEC[Session / CSRF / ADMIN filters]
  SEC --> CTRL[Controller: request mapping / DTO]
  CTRL --> SVC[ProductService: validation / version / transaction]
  SVC --> REPO[ProductRepository]
  REPO --> DB[(PostgreSQL)]
  SVC --> STORE[ProductImageStorage]
  STORE --> FILES[(Image files)]
```

DBcommitกับfilesystemไม่atomic ต้องจัดลำดับnewfile/DB/aftercommitcleanupและทดสอบfailurepaths ไม่เรียกstorageตรงจากAngularหรือRepository

## 8. การยืนยันและขอบเขตที่ยังไม่ทำ

- Auditนี้ตรวจimplementationเท่านั้น ไม่เชื่อมmainDBและไม่เปิดแอป
- การผ่านPhase1.5เป็นหลักฐานก่อนหน้า ไม่ใช่การเปิดFlywayกับmainแล้ว
- ไม่พบduplicate/misplacedsourceในapp/productที่ตรวจ; เก็บcomponent/service/modelเดิมและrefactorทีละจุด
- Phase2เริ่มงานDTO/error/serviceboundariesก่อนfeatureupdate ไม่รวมJWT/categoryCRUD/cart/orders/payment/Tailwindrolloutโดยอัตโนมัติ
- Contractที่ยืนยันแล้วแต่ยังไม่implementอยู่ใน[API Contract](phase-1.6-api-contract.md) และแตกเป็นงานใน[Phase2Plan](phase-2-product-crud-plan.md)


## 9. Final Document Decisions — R1–R3 Resolved

ส่วนนี้เป็นข้อกำหนดสำหรับงานในอนาคต ไม่เปลี่ยน Current implementation ที่อธิบายด้านบน

| Decision | ขอบเขตและ Dependency |
|---|---|
| R1 | P2.6แก้metadataเท่านั้นและรักษารูป/ลำดับ/filesทั้งหมด;P2.8เริ่มimage referencesและfile lifecycle ไม่เกิดdependencyย้อนกลับ |
| R2 | PUTต้องมีdescriptionkeyแต่nullได้ ใช้presence-aware boundaryก่อนDTO ไม่ใช้@NotNullกับdescription;tests omitted400/nullผ่าน/ผิดtype400;P2.8ใช้กฎเดียวกันกับJSONpart |
| R3 | P2.1ProductResponsefieldsตรงCurrent ไม่มีversion/category;priceBigDecimal→JSONnumber;P2.1aไม่เชื่อมController,SpringContext,PostgreSQLหรือFlyway |
| P2.1b | ต้องตรวจAngular Product.price:number,formrequestprice:string,DecimalPipe,nullและimageorderก่อนเชื่อมController;ไม่เปลี่ยนresponseเป็นdecimalstring |
| Version gate | เตรียมและทดสอบmigrationใหม่บนtargettestก่อนเพิ่มversionลงEntity;locking/Hibernatevalidateผ่านก่อนเพิ่มversionจริงในresponse |
| Final Phase2 | responsefieldsเดิม+version ไม่มีcategory;adminlistเป็นpageหลังP2.4;publiclistยังarray;รูปeditเริ่มP2.8และomittedimagesรักษาmetadata-onlyclientเดิม |
| Deactivate | DELETEตั้งactive=false ไม่ลบแถวหรือไฟล์;PUTเปิดคืนได้;URLรูปเดิมยังpublic |
| Main DB | firststep_tcgยังไม่ได้FlywayBaseline,Flywayยังoffและddl-auto=update ห้ามเปิดBackendที่เปลี่ยนEntityใหม่ชี้main;rolloutต้องอนุมัติแยก |

Pureunit testของP2.1aใช้Javaobjectsและstandaloneserializerได้โดยไม่สร้างSpringContext;ไม่ใช้@SpringBootTestหรือdatabasefixture การเปิดแอปหรือintegrationtestเริ่มภายหลังด้วยtesttargetที่ตรวจแล้วเท่านั้น

รายละเอียดpresencevalidationและresponseตามstageอยู่ในAPIContract ส่วนลำดับงานย่อยและtestcasesอยู่ในPhase2Plan การfinalizeเอกสารครั้งนี้ไม่อนุมัติเริ่มPhase2
