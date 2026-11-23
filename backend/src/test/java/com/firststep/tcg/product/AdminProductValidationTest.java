package com.firststep.tcg.product;

import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.firststep.tcg.ApiErrors;

class AdminProductValidationTest {

    @Test
    void shouldRejectBlankProductName() throws Exception {

        // Arrange: สร้าง Mock Dependencies
        ProductService service = mock(ProductService.class);
        ProductImageStorage storage = mock(ProductImageStorage.class);

        AdminProductController controller
                = new AdminProductController(service, storage);

        // สร้าง Spring MVC จำลอง
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new ApiErrors())
                .build();

        // ข้อมูลทดสอบ: ชื่อสินค้าเป็นค่าว่าง
        String json = """
                {
                    "name": "",
                    "description": "Starter Deck",
                    "price": 299.00,
                    "stock": 10
                }
                """;

        // Act + Assert: ส่ง HTTP POST และตรวจผล
        mvc.perform(post("/api/admin/products")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("กรุณาระบุชื่อสินค้า"));

        // Service ต้องไม่ถูกเรียกเมื่อข้อมูลผิด
        verifyNoInteractions(service, storage);
    }

    @Test
    void shouldRejectNegativeProductPrice() throws Exception {

        // TODO 1: สร้าง Mock ProductService และ ProductImageStorage
        // TODO 2: สร้าง AdminProductController
        // TODO 3: สร้าง MockMvc และเชื่อม ApiErrors
        // TODO 4: สร้าง JSON ที่มี price = -100
        // TODO 5: ส่ง POST /api/admin/products
        // TODO 6: ตรวจ HTTP 400 และข้อความ Validation
        // TODO 7: ตรวจว่า Service และ Storage ไม่ถูกเรียก
    }

    @Test
    void shouldRejectNegativeStock() throws Exception {

        // ARRANGE: เตรียม Dependencies จำลอง
        ProductService service = mock(ProductService.class);
        ProductImageStorage storage = mock(ProductImageStorage.class);

        AdminProductController controller
                = new AdminProductController(service, storage);

        // สร้าง Spring MVC จำลอง
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new ApiErrors())
                .build();

        // เตรียมข้อมูลที่มีสต็อกติดลบ
        String json = """
            {
                "name": "Vanguard Deck",
                "description": "Starter Deck",
                "price": 299.00,
                "stock": -5
            }
            """;

        // ACT + ASSERT: ส่ง Request และตรวจ Response
        mvc.perform(post("/api/admin/products")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("สต็อกต้องไม่ติดลบ"));

        // ตรวจว่า Service และ Storage ไม่ถูกเรียก
        verifyNoInteractions(service, storage);
    }

}
