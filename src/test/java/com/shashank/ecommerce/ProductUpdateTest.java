package com.shashank.ecommerce;

import com.jayway.jsonpath.JsonPath;
import com.shashank.ecommerce.cart.dto.AddCartItemRequestDto;
import com.shashank.ecommerce.cart.service.CartItemService;
import com.shashank.ecommerce.cart.service.CartService;
import com.shashank.ecommerce.category.entity.Category;
import com.shashank.ecommerce.category.repository.CategoryRepository;
import com.shashank.ecommerce.order.service.OrderService;
import com.shashank.ecommerce.payment.dto.CreatePaymentRequestDto;
import com.shashank.ecommerce.payment.entity.PaymentMethod;
import com.shashank.ecommerce.payment.service.PaymentService;
import com.shashank.ecommerce.security.CustomUserDetails;
import com.shashank.ecommerce.security.JwtService;
import com.shashank.ecommerce.user.entity.Address;
import com.shashank.ecommerce.user.entity.Role;
import com.shashank.ecommerce.user.entity.User;
import com.shashank.ecommerce.user.entity.UserStatus;
import com.shashank.ecommerce.user.repository.AddressRepository;
import com.shashank.ecommerce.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Editing a product changes its details, never its stock. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:productupdate;MODE=MySQL")
@ActiveProfiles("test")
class ProductUpdateTest {

    @Autowired private Environment environment;
    @Autowired private JwtService jwtService;
    @Autowired private OrderService orderService;
    @Autowired private PaymentService paymentService;
    @Autowired private CartService cartService;
    @Autowired private CartItemService cartItemService;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;

    private final HttpClient http = HttpClient.newHttpClient();

    private String adminToken;
    private Long customer;
    private Long category;
    private Integer product;

    @BeforeEach
    void createUsersAndProduct() throws Exception {
        adminToken = jwtService.generateToken(new CustomUserDetails(createUser(Role.ADMIN)));
        customer = createUser(Role.CUSTOMER).getId();
        Category newCategory = new Category();
        newCategory.setName("Category " + UUID.randomUUID());
        category = categoryRepository.save(newCategory).getId();

        HttpResponse<String> created = send("POST", "/products", body(100, ",\"stockQuantity\":10"));
        assertEquals(201, created.statusCode(), created.body());
        assertStock(10, 0, created);
        product = JsonPath.read(created.body(), "$.id");
    }

    @Test
    void editingThePriceDoesNotUndoSales() throws Exception {
        sell(4);
        assertStock(6, 0, getProduct());

        // The form still holds the stock from before the sale
        HttpResponse<String> updated = update(body(120, ",\"stockQuantity\":10"));

        assertEquals(200, updated.statusCode(), updated.body());
        assertStock(6, 0, updated);
        assertStock(6, 0, getProduct());
        assertEquals(120.0, JsonPath.<Number>read(getProduct().body(), "$.price").doubleValue());
    }

    @Test
    void updateNeedsNoStockAndShowsTheCurrentNumbers() throws Exception {
        placeOrder(3);

        HttpResponse<String> updated = update(body(120, ""));

        assertEquals(200, updated.statusCode(), updated.body());
        assertStock(10, 3, updated);
    }

    @Test
    void anyStockValueSentWithAnUpdateIsIgnored() throws Exception {
        for (String stock : new String[]{"0", "-5", "999", "null"}) {
            HttpResponse<String> updated = update(body(120, ",\"stockQuantity\":" + stock));

            assertEquals(200, updated.statusCode(), updated.body());
            assertStock(10, 0, updated);
        }
    }

    @Test
    void stockStillChangesThroughTheInventoryEndpoint() throws Exception {
        assertEquals(200, send("PUT", "/inventory/" + product, "{\"quantity\":25}").statusCode());

        assertStock(25, 0, getProduct());
    }

    @Test
    void creatingAProductStillNeedsStock() throws Exception {
        HttpResponse<String> response = send("POST", "/products", body(100, ""));

        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("Stock quantity is required"), response.body());
    }

    @Test
    void updateStillChecksTheOtherFields() throws Exception {
        HttpResponse<String> response = update("{\"name\":\"X\",\"price\":-1,\"description\":\"%s\",\"brand\":\"%s\"}"
                .formatted("d".repeat(1001), "b".repeat(101)));
        assertEquals(400, response.statusCode(), response.body());
        for (String field : new String[]{"name", "price", "description", "brand", "categoryId"}) {
            assertTrue(response.body().contains("\"" + field + "\":"), field + " in " + response.body());
        }

        assertEquals(400, update(body(10_000_000_000L, ",\"stockQuantity\":1")).statusCode());
        assertEquals(404, send("PUT", "/products/9999", body(100, ",\"stockQuantity\":1")).statusCode());
    }

    // ---------- Helpers ----------

    private void assertStock(int stock, int reserved, HttpResponse<String> response) {
        assertEquals(stock, JsonPath.<Integer>read(response.body(), "$.stockQuantity"), "stock");
        assertEquals(reserved, JsonPath.<Integer>read(response.body(), "$.reservedQuantity"), "reserved");
        assertEquals(stock - reserved, JsonPath.<Integer>read(response.body(), "$.availableQuantity"), "available");
    }

    private String body(long price, String extra) {
        return "{\"name\":\"Phone\",\"price\":%d,\"categoryId\":%d%s}".formatted(price, category, extra);
    }

    private Long placeOrder(int quantity) {
        AddCartItemRequestDto request = new AddCartItemRequestDto();
        request.setProductId(product.longValue());
        request.setQuantity(quantity);
        cartItemService.addItem(customer, request);
        return orderService.createOrder(customer, null).getId();
    }

    private void sell(int quantity) {
        Long order = placeOrder(quantity);
        CreatePaymentRequestDto request = new CreatePaymentRequestDto();
        request.setMethod(PaymentMethod.UPI);
        paymentService.createPayment(order, request);
        paymentService.markPaymentSuccessful(order);
    }

    private User createUser(Role role) {
        User user = new User();
        user.setName("Test");
        user.setEmail(UUID.randomUUID() + "@example.com");
        user.setPassword("not-used");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        user = userRepository.save(user);

        Address address = new Address();
        address.setUser(user);
        address.setAddressLine1("Street 1");
        address.setCity("City");
        address.setState("State");
        address.setPostalCode("000000");
        address.setCountry("India");
        address.setAddressType("HOME");
        address.setIsDefault(true);
        addressRepository.save(address);

        cartService.createCart(user.getId());
        return user;
    }

    private HttpResponse<String> getProduct() throws Exception {
        return send("GET", "/products/" + product, "");
    }

    private HttpResponse<String> update(String body) throws Exception {
        return send("PUT", "/products/" + product, body);
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:"
                        + environment.getProperty("local.server.port") + "/api" + path))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + adminToken)
                .method(method, HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
