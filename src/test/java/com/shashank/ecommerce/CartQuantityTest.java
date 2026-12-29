package com.shashank.ecommerce;

import com.jayway.jsonpath.JsonPath;
import com.shashank.ecommerce.cart.entity.Cart;
import com.shashank.ecommerce.cart.entity.CartItem;
import com.shashank.ecommerce.cart.repository.CartItemRepository;
import com.shashank.ecommerce.cart.repository.CartRepository;
import com.shashank.ecommerce.cart.service.CartService;
import com.shashank.ecommerce.category.entity.Category;
import com.shashank.ecommerce.category.repository.CategoryRepository;
import com.shashank.ecommerce.inventory.dto.InventoryDto;
import com.shashank.ecommerce.inventory.dto.UpdateInventoryRequestDto;
import com.shashank.ecommerce.inventory.service.InventoryService;
import com.shashank.ecommerce.order.repository.OrderRepository;
import com.shashank.ecommerce.product.dto.AddProductRequestDto;
import com.shashank.ecommerce.product.repository.ProductRepository;
import com.shashank.ecommerce.product.service.ProductService;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A cart item may have a quantity of 1 to 10, and not more than the available stock. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:cartquantity;MODE=MySQL")
@ActiveProfiles("test")
class CartQuantityTest {

    private static final String MESSAGE = "must be between 1 and 10";

    @Autowired private Environment environment;
    @Autowired private JwtService jwtService;
    @Autowired private CartService cartService;
    @Autowired private ProductService productService;
    @Autowired private InventoryService inventoryService;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private CartRepository cartRepository;
    @Autowired private CartItemRepository cartItemRepository;
    @Autowired private OrderRepository orderRepository;

    private final HttpClient http = HttpClient.newHttpClient();

    private Long user;
    private Long product;
    private String token;

    @BeforeEach
    void createCustomerAndProduct() {
        User customer = new User();
        customer.setName("Customer");
        customer.setEmail(UUID.randomUUID() + "@example.com");
        customer.setPassword("not-used");
        customer.setRole(Role.CUSTOMER);
        customer.setStatus(UserStatus.ACTIVE);
        customer = userRepository.save(customer);
        user = customer.getId();
        token = jwtService.generateToken(new CustomUserDetails(customer));

        Address address = new Address();
        address.setUser(customer);
        address.setAddressLine1("Street 1");
        address.setCity("City");
        address.setState("State");
        address.setPostalCode("000000");
        address.setCountry("India");
        address.setAddressType("HOME");
        address.setIsDefault(true);
        addressRepository.save(address);

        cartService.createCart(user);
        product = createProduct();
    }

    // ---------- Adding to the cart ----------

    @ParameterizedTest
    @ValueSource(ints = {1, 10})
    void quantityFromOneToTenIsAccepted(int quantity) throws Exception {
        assertEquals(201, addToCart(quantity).statusCode());

        assertEquals(List.of(quantity), cartQuantities());
    }

    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, -1, 0, 11, Integer.MAX_VALUE})
    void quantityOutsideOneToTenIsRejected(int quantity) throws Exception {
        assertBadQuantity(addToCart(quantity));

        assertEquals(List.of(), cartQuantities());
    }

    // ---------- Updating the quantity by adding the same product again ----------

    @Test
    void addingMoreIsAcceptedUpToTenInTotal() throws Exception {
        addToCart(4);

        assertEquals(201, addToCart(6).statusCode());

        assertEquals(List.of(10), cartQuantities());
    }

    @Test
    void addingMoreIsRejectedWhenTheTotalPassesTen() throws Exception {
        addToCart(6);

        assertBadQuantity(addToCart(5));

        assertEquals(List.of(6), cartQuantities());
    }

    @Test
    void addingMoreCannotOverflowToANegativeQuantity() throws Exception {
        saveCartItem(product, Integer.MAX_VALUE);

        assertBadQuantity(addToCart(1));

        assertEquals(List.of(Integer.MAX_VALUE), cartQuantities());
    }

    // ---------- Adding more than the available stock ----------

    @Test
    void addingMoreThanTheStockIsRejected() throws Exception {
        setStock(5);

        assertInsufficientStock(addToCart(6));
        assertEquals(List.of(), cartQuantities());

        assertEquals(201, addToCart(5).statusCode());
        assertEquals(List.of(5), cartQuantities());
    }

    @Test
    void quantityAlreadyInTheCartCountsTowardsTheStock() throws Exception {
        setStock(5);
        addToCart(3);

        assertInsufficientStock(addToCart(3));
        assertEquals(List.of(3), cartQuantities());

        assertEquals(201, addToCart(2).statusCode());
        assertEquals(List.of(5), cartQuantities());
    }

    @Test
    void stockReservedByOthersCannotBeAdded() throws Exception {
        setStock(5);
        inventoryService.reserveStock(product, 4);

        assertInsufficientStock(addToCart(2));
        assertEquals(List.of(), cartQuantities());

        assertEquals(201, addToCart(1).statusCode());
        assertEquals(List.of(1), cartQuantities());
    }

    @Test
    void passingTenIsStillA400WhenStockIsAlsoLow() throws Exception {
        setStock(5);
        addToCart(4);

        assertBadQuantity(addToCart(7));
        assertEquals(List.of(4), cartQuantities());
    }

    // ---------- Checkout with bad quantities already in the database ----------

    @ParameterizedTest
    @ValueSource(ints = {-95, 0, 11})
    void checkoutRejectsAnInvalidQuantity(int quantity) throws Exception {
        // A valid item too, so the order total alone would look normal
        saveCartItem(createProduct(), 10);
        saveCartItem(product, quantity);
        long ordersBefore = orderRepository.count();

        assertBadQuantity(send("/users/" + user + "/orders", "{}"));

        assertEquals(ordersBefore, orderRepository.count());
        assertEquals(2, cartQuantities().size());
        InventoryDto stock = inventoryService.getInventoryByProductId(product);
        assertEquals(100, stock.getQuantity());
        assertEquals(0, stock.getReservedQuantity());
    }

    // ---------- Helpers ----------

    private void assertBadQuantity(HttpResponse<String> response) {
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains(MESSAGE), response.body());
    }

    private void assertInsufficientStock(HttpResponse<String> response) {
        assertEquals(409, response.statusCode(), response.body());
        assertEquals("Insufficient stock for product: Phone",
                JsonPath.read(response.body(), "$.message"));
    }

    private void setStock(int quantity) {
        UpdateInventoryRequestDto request = new UpdateInventoryRequestDto();
        request.setQuantity(quantity);
        inventoryService.updateInventory(product, request);
    }

    private Long createProduct() {
        Category category = new Category();
        category.setName("Category " + UUID.randomUUID());
        category = categoryRepository.save(category);

        AddProductRequestDto request = new AddProductRequestDto();
        request.setName("Phone");
        request.setPrice(new BigDecimal("100.00"));
        request.setStockQuantity(100);
        request.setCategoryId(category.getId());
        return productService.createProduct(request).getId();
    }

    /** Saves directly, like rows created before the limit existed. */
    private void saveCartItem(Long productId, int quantity) {
        Cart cart = cartRepository.findByUserId(user).orElseThrow();
        CartItem item = new CartItem();
        item.setCart(cart);
        item.setProduct(productRepository.findById(productId).orElseThrow());
        item.setQuantity(quantity);
        cartItemRepository.save(item);
    }

    private List<Integer> cartQuantities() {
        Cart cart = cartRepository.findByUserId(user).orElseThrow();
        return cartItemRepository.findByCartId(cart.getId())
                .stream()
                .map(CartItem::getQuantity)
                .toList();
    }

    private HttpResponse<String> addToCart(int quantity) throws Exception {
        return send("/users/" + user + "/cart/items",
                "{\"productId\":%d,\"quantity\":%d}".formatted(product, quantity));
    }

    private HttpResponse<String> send(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:"
                        + environment.getProperty("local.server.port") + "/api" + path))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
