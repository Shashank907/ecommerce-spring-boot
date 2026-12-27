package com.shashank.ecommerce;

import com.jayway.jsonpath.JsonPath;
import com.shashank.ecommerce.category.entity.Category;
import com.shashank.ecommerce.category.repository.CategoryRepository;
import com.shashank.ecommerce.inventory.dto.InventoryDto;
import com.shashank.ecommerce.inventory.service.InventoryService;
import com.shashank.ecommerce.product.dto.AddProductRequestDto;
import com.shashank.ecommerce.product.service.ProductService;
import com.shashank.ecommerce.security.CustomUserDetails;
import com.shashank.ecommerce.security.JwtService;
import com.shashank.ecommerce.user.entity.Role;
import com.shashank.ecommerce.user.entity.User;
import com.shashank.ecommerce.user.entity.UserStatus;
import com.shashank.ecommerce.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Admins set the total stock. Only orders and payments change the reserved quantity. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:inventoryupdate;MODE=MySQL")
@ActiveProfiles("test")
class InventoryUpdateTest {

    @Autowired private Environment environment;
    @Autowired private JwtService jwtService;
    @Autowired private InventoryService inventoryService;
    @Autowired private ProductService productService;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private final HttpClient http = HttpClient.newHttpClient();

    private String adminToken;
    private Long product;

    @BeforeEach
    void createAdminAndProductWithReservedStock() {
        User admin = new User();
        admin.setName("Admin");
        admin.setEmail(UUID.randomUUID() + "@example.com");
        admin.setPassword("not-used");
        admin.setRole(Role.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);
        adminToken = jwtService.generateToken(new CustomUserDetails(userRepository.save(admin)));

        product = createProduct(5);
        inventoryService.reserveStock(product, 2);
    }

    @Test
    void adminCannotOverwriteTheReservedQuantity() throws Exception {
        HttpResponse<String> response = update("{\"quantity\":5,\"reservedQuantity\":0}");

        assertEquals(200, response.statusCode(), response.body());
        assertStock(5, 2);
    }

    @Test
    void adminSetsOnlyTheStockAndStillSeesTheReservedQuantity() throws Exception {
        HttpResponse<String> response = update("{\"quantity\":8}");

        assertEquals(200, response.statusCode(), response.body());
        assertEquals(8, JsonPath.<Integer>read(response.body(), "$.quantity"));
        assertEquals(2, JsonPath.<Integer>read(response.body(), "$.reservedQuantity"));
        assertEquals(6, JsonPath.<Integer>read(response.body(), "$.availableQuantity"));
        assertStock(8, 2);
    }

    @Test
    void stockCanEqualButNotGoBelowTheReservedQuantity() throws Exception {
        assertBelowReserved(2, update("{\"quantity\":1}"));
        assertStock(5, 2);

        assertEquals(200, update("{\"quantity\":2}").statusCode());
        assertStock(2, 2);
    }

    @Test
    void updateWaitsForAnOrderThatIsReservingStock() throws Exception {
        CompletableFuture<HttpResponse<String>> update =
                new TransactionTemplate(transactionManager).execute(status -> {
                    // Locks the row, as checkout does, until this transaction ends
                    inventoryService.reserveStock(product, 2);

                    CompletableFuture<HttpResponse<String>> request =
                            CompletableFuture.supplyAsync(() -> updateUnchecked("{\"quantity\":3}"));
                    assertThrows(TimeoutException.class,
                            () -> request.get(500, TimeUnit.MILLISECONDS));
                    return request;
                });

        // It must see the 4 reserved now, not the 2 from before
        assertBelowReserved(4, update.get(10, TimeUnit.SECONDS));
        assertStock(5, 4);
    }

    @Test
    void simultaneousUpdateAndReservationNeverOversell() throws Exception {
        for (int round = 0; round < 10; round++) {
            product = createProduct(5);
            CountDownLatch start = new CountDownLatch(1);
            CompletableFuture<Boolean> reserved = CompletableFuture.supplyAsync(() -> {
                await(start);
                try {
                    inventoryService.reserveStock(product, 5);
                    return true;
                } catch (IllegalArgumentException e) {
                    return false;
                }
            });
            CompletableFuture<Integer> updated = CompletableFuture.supplyAsync(() -> {
                await(start);
                return updateUnchecked("{\"quantity\":3}").statusCode();
            });
            start.countDown();

            // Whoever is first wins, and the other one is refused
            if (reserved.get(10, TimeUnit.SECONDS)) {
                assertEquals(409, updated.get(10, TimeUnit.SECONDS));
                assertStock(5, 5);
            } else {
                assertEquals(200, updated.get(10, TimeUnit.SECONDS));
                assertStock(3, 0);
            }
        }
    }

    // ---------- Helpers ----------

    private void assertBelowReserved(int reserved, HttpResponse<String> response) {
        assertEquals(409, response.statusCode(), response.body());
        assertTrue(response.body().contains(
                "Stock cannot be less than the reserved quantity: " + reserved), response.body());
    }

    private void assertStock(int quantity, int reserved) {
        InventoryDto stock = inventoryService.getInventoryByProductId(product);
        assertEquals(quantity, stock.getQuantity(), "quantity");
        assertEquals(reserved, stock.getReservedQuantity(), "reserved");
    }

    private Long createProduct(int stock) {
        Category category = new Category();
        category.setName("Category " + UUID.randomUUID());
        category = categoryRepository.save(category);

        AddProductRequestDto request = new AddProductRequestDto();
        request.setName("Phone");
        request.setPrice(new BigDecimal("100.00"));
        request.setStockQuantity(stock);
        request.setCategoryId(category.getId());
        return productService.createProduct(request).getId();
    }

    private void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpResponse<String> updateUnchecked(String body) {
        try {
            return update(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpResponse<String> update(String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:"
                        + environment.getProperty("local.server.port") + "/api/inventory/" + product))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + adminToken)
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
