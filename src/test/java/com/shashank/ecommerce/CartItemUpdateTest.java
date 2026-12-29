package com.shashank.ecommerce;

import com.jayway.jsonpath.JsonPath;
import com.shashank.ecommerce.cart.dto.AddCartItemRequestDto;
import com.shashank.ecommerce.cart.repository.CartItemRepository;
import com.shashank.ecommerce.cart.repository.CartRepository;
import com.shashank.ecommerce.cart.service.CartItemService;
import com.shashank.ecommerce.cart.service.CartService;
import com.shashank.ecommerce.category.entity.Category;
import com.shashank.ecommerce.category.repository.CategoryRepository;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** PUT /users/{userId}/cart/items/{itemId} sets the quantity of a cart item. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:cartitemupdate;MODE=MySQL")
@ActiveProfiles("test")
class CartItemUpdateTest {

    @Autowired private Environment environment;
    @Autowired private JwtService jwtService;
    @Autowired private CartService cartService;
    @Autowired private CartItemService cartItemService;
    @Autowired private ProductService productService;
    @Autowired private InventoryService inventoryService;
    @Autowired private UserRepository userRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private CartRepository cartRepository;
    @Autowired private CartItemRepository cartItemRepository;
    @Autowired private TransactionTemplate transaction;

    private final HttpClient http = HttpClient.newHttpClient();

    private User customer;
    private User other;
    private Long product;
    private Long item;

    /** The customer has 2 of a product with 20 in stock. */
    @BeforeEach
    void createCartWithTwoItems() {
        customer = createCustomerWithCart();
        other = createCustomerWithCart();
        product = createProduct(20);
        item = addToCart(customer, product, 2);
    }

    // ---------- Setting the quantity ----------

    @Test
    void quantityIsSetAndNotAdded() throws Exception {
        HttpResponse<String> response = update(customer, customer, item, "{\"quantity\":3}");

        assertEquals(200, response.statusCode(), response.body());
        assertEquals(item.intValue(), JsonPath.<Integer>read(response.body(), "$.id"));
        assertEquals(3, JsonPath.<Integer>read(response.body(), "$.quantity"));
        assertEquals(300.0, JsonPath.<Number>read(response.body(), "$.subtotal").doubleValue());
        assertQuantity(3);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10})
    void quantityFromOneToTenIsAccepted(int quantity) throws Exception {
        HttpResponse<String> response =
                update(customer, customer, item, "{\"quantity\":" + quantity + "}");

        assertEquals(200, response.statusCode(), response.body());
        assertQuantity(quantity);
    }

    // ---------- Quantity must be 1 to 10 ----------

    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, -1, 0, 11, Integer.MAX_VALUE})
    void quantityOutsideOneToTenIsRejected(int quantity) throws Exception {
        HttpResponse<String> response =
                update(customer, customer, item, "{\"quantity\":" + quantity + "}");

        assertQuantityError(response, "Quantity must be between 1 and 10");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"quantity\":null}"})
    void missingQuantityIsRejected(String body) throws Exception {
        assertQuantityError(update(customer, customer, item, body), "Quantity is required");
    }

    // ---------- Stock ----------

    @Test
    void onlyAvailableStockCounts() throws Exception {
        Long scarce = createProduct(5);
        item = addToCart(customer, scarce, 2);
        inventoryService.reserveStock(scarce, 1); // 4 left for this customer

        assertError(update(customer, customer, item, "{\"quantity\":5}"),
                409, "Insufficient stock for product: Phone");
        assertQuantity(2);

        assertEquals(200, update(customer, customer, item, "{\"quantity\":4}").statusCode());
        assertQuantity(4);
        // A cart does not reserve anything
        assertEquals(1, inventoryService.getInventoryByProductId(scarce).getReservedQuantity());
    }

    // ---------- The item must be in this user's cart ----------

    @Test
    void unknownItemIsNotFound() throws Exception {
        assertError(update(customer, customer, 999999L, "{\"quantity\":3}"),
                404, "Cart item not found with id: 999999");
    }

    @Test
    void itemInAnotherUsersCartIsNotFound() throws Exception {
        assertError(update(other, other, item, "{\"quantity\":3}"),
                404, "Cart item not found with id: " + item);
        assertQuantity(2);
    }

    // ---------- Users can only change their own cart ----------

    @Test
    void anotherUsersCartIsForbidden() throws Exception {
        HttpResponse<String> response = update(other, customer, item, "{\"quantity\":3}");

        assertEquals(403, response.statusCode(), response.body());
        assertQuantity(2);
    }

    @Test
    void loginIsRequired() throws Exception {
        HttpResponse<String> response = update(null, customer, item, "{\"quantity\":3}");

        assertEquals(401, response.statusCode(), response.body());
        assertQuantity(2);
    }

    // ---------- Checkout at the same time ----------

    /** Checkout locks the cart and empties it, so a waiting update finds no item. */
    @Test
    void updateWaitsWhileTheCartIsBeingOrdered() throws Exception {
        CompletableFuture<HttpResponse<String>> update = transaction.execute(status -> {
            cartRepository.findByUserIdForUpdate(customer.getId()).orElseThrow();

            CompletableFuture<HttpResponse<String>> waiting = http.sendAsync(
                    request(customer, customer, item, "{\"quantity\":3}"),
                    HttpResponse.BodyHandlers.ofString());
            assertThrows(TimeoutException.class,
                    () -> waiting.get(700, TimeUnit.MILLISECONDS));

            cartItemRepository.deleteById(item);
            return waiting;
        });

        assertError(update.get(10, TimeUnit.SECONDS),
                404, "Cart item not found with id: " + item);
    }

    // ---------- Helpers ----------

    private void assertQuantity(int expected) {
        assertEquals(expected, cartItemRepository.findById(item).orElseThrow().getQuantity());
    }

    private void assertQuantityError(HttpResponse<String> response, String message) {
        assertEquals(400, response.statusCode(), response.body());
        assertEquals(message, JsonPath.read(response.body(), "$.fieldErrors.quantity"));
        assertQuantity(2);
    }

    private void assertError(HttpResponse<String> response, int status, String message) {
        assertEquals(status, response.statusCode(), response.body());
        assertEquals(status, JsonPath.<Integer>read(response.body(), "$.status"));
        assertEquals(message, JsonPath.read(response.body(), "$.message"));
    }

    private User createCustomerWithCart() {
        User user = new User();
        user.setName("Customer");
        user.setEmail(UUID.randomUUID() + "@example.com");
        user.setPassword("not-used");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user = userRepository.save(user);
        cartService.createCart(user.getId());
        return user;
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

    private Long addToCart(User user, Long productId, int quantity) {
        AddCartItemRequestDto request = new AddCartItemRequestDto();
        request.setProductId(productId);
        request.setQuantity(quantity);
        return cartItemService.addItem(user.getId(), request).getId();
    }

    private HttpResponse<String> update(
            User loggedIn, User cartOwner, Long itemId, String body) throws Exception {
        return http.send(request(loggedIn, cartOwner, itemId, body),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(User loggedIn, User cartOwner, Long itemId, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:"
                        + environment.getProperty("local.server.port") + "/api/users/"
                        + cartOwner.getId() + "/cart/items/" + itemId))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body));
        if (loggedIn != null) {
            request.header("Authorization",
                    "Bearer " + jwtService.generateToken(new CustomUserDetails(loggedIn)));
        }
        return request.build();
    }
}
