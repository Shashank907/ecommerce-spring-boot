package com.shashank.ecommerce;

import com.shashank.ecommerce.cart.dto.AddCartItemRequestDto;
import com.shashank.ecommerce.cart.service.CartItemService;
import com.shashank.ecommerce.cart.service.CartService;
import com.shashank.ecommerce.category.entity.Category;
import com.shashank.ecommerce.category.repository.CategoryRepository;
import com.shashank.ecommerce.coupon.dto.request.CreateCouponRequest;
import com.shashank.ecommerce.coupon.dto.request.UpdateCouponRequest;
import com.shashank.ecommerce.coupon.dto.response.CouponResponse;
import com.shashank.ecommerce.coupon.enums.DiscountType;
import com.shashank.ecommerce.coupon.service.CouponService;
import com.shashank.ecommerce.inventory.dto.InventoryDto;
import com.shashank.ecommerce.inventory.service.InventoryService;
import com.shashank.ecommerce.order.service.OrderService;
import com.shashank.ecommerce.payment.dto.CreatePaymentRequestDto;
import com.shashank.ecommerce.payment.entity.PaymentMethod;
import com.shashank.ecommerce.payment.service.PaymentService;
import com.shashank.ecommerce.product.dto.AddProductRequestDto;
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
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A coupon use belongs to an order: counted when it is placed, given back once if it is cancelled. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:couponusage;MODE=MySQL")
@ActiveProfiles("test")
class CouponUsageTest {

    @Autowired private Environment environment;
    @Autowired private JwtService jwtService;
    @Autowired private CouponService couponService;
    @Autowired private OrderService orderService;
    @Autowired private PaymentService paymentService;
    @Autowired private InventoryService inventoryService;
    @Autowired private ProductService productService;
    @Autowired private CartService cartService;
    @Autowired private CartItemService cartItemService;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    private final HttpClient http = HttpClient.newHttpClient();

    private User customer;
    private Long user;
    private Long product;

    @BeforeEach
    void createCustomerAndProduct() {
        customer = createUser(Role.CUSTOMER);
        user = customer.getId();
        product = createProduct(1000);
    }

    // ---------- Counting ----------

    @Test
    void useIsCountedWhenOrderedAndNotAgainWhenPaid() {
        CouponResponse coupon = createCoupon(5);

        Long order = placeOrder(user, coupon);
        assertEquals(1, used(coupon));

        startPayment(order);
        paymentService.markPaymentSuccessful(order);
        paymentService.markPaymentSuccessful(order);
        assertEquals(1, used(coupon));
    }

    @Test
    void failedOrderDoesNotUseTheCoupon() {
        CouponResponse coupon = createCoupon(5);
        Long scarce = createProduct(2);
        addToCart(user, scarce, 2);
        // Another customer reserves one after it was added to the cart
        inventoryService.reserveStock(scarce, 1);

        assertThrows(IllegalArgumentException.class,
                () -> orderService.createOrder(user, coupon.code()));

        assertEquals(0, used(coupon));
    }

    @Test
    void reachedLimitIsRefusedWith409() throws Exception {
        CouponResponse coupon = createCoupon(1);
        placeOrder(user, coupon);
        addToCart(user, product, 1);

        assertLimitReached(send("POST", "/users/" + user + "/orders", customer,
                "{\"couponCode\":\"%s\"}".formatted(coupon.code())));
        assertLimitReached(send("POST", "/coupons/apply", customer,
                "{\"code\":\"%s\",\"orderAmount\":100}".formatted(coupon.code())));

        assertEquals(1, used(coupon));
        assertEquals(1, reserved(product));
        assertEquals(1, cartItemService.getCartItems(user).size());
    }

    @Test
    void simultaneousOrdersCannotPassTheLimit() throws Exception {
        for (int round = 0; round < 3; round++) {
            CouponResponse coupon = createCoupon(3);
            List<Runnable> orders = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                // Different products, so only the coupon can make them wait
                Long buyer = createUser(Role.CUSTOMER).getId();
                addToCart(buyer, createProduct(5), 1);
                orders.add(() -> orderService.createOrder(buyer, coupon.code()));
            }

            assertEquals(3, succeeded(runTogether(orders)));
            assertEquals(3, used(coupon));
        }
    }

    // ---------- Giving the use back ----------

    enum Ending { CANCELLED, EXPIRED, PAYMENT_FAILED, CANCELLED_AFTER_PAYMENT, REFUNDED }

    @ParameterizedTest
    @EnumSource
    void useIsGivenBackExactlyOnce(Ending ending) {
        CouponResponse coupon = createCoupon(2);
        placeOrder(user, coupon);
        Long order = placeOrder(user, coupon);
        assertEquals(2, used(coupon));
        startPayment(order);

        end(order, ending);
        assertEquals(1, used(coupon));

        // Every way of ending it again changes nothing
        for (Ending again : Ending.values()) {
            try {
                end(order, again);
            } catch (IllegalArgumentException expected) {
                // Refused, because the order is already cancelled
            }
        }
        assertEquals(1, used(coupon));

        // The use is free for another order
        placeOrder(user, coupon);
        assertEquals(2, used(coupon));
    }

    @Test
    void simultaneousEndingsGiveTheUseBackOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            CouponResponse coupon = createCoupon(5);
            placeOrder(user, coupon);
            Long order = placeOrder(user, coupon);
            startPayment(order);

            runTogether(List.of(
                    () -> orderService.cancelOrder(user, order),
                    () -> orderService.cancelUnpaidOrder(order),
                    () -> paymentService.markPaymentFailed(order)));

            assertEquals(1, used(coupon));
        }
    }

    // ---------- Changing the coupon ----------

    @Test
    void codeOfAUsedCouponCannotBeChanged() throws Exception {
        CouponResponse coupon = createCoupon(5);
        Long order = placeOrder(user, coupon);
        startPayment(order);
        User admin = createUser(Role.ADMIN);
        String path = "/admin/coupons/" + coupon.id();

        HttpResponse<String> response = send("PUT", path, admin, updateJson("NEW" + coupon.code()));
        assertEquals(409, response.statusCode(), response.body());
        assertTrue(response.body().contains("Coupon code cannot be changed"), response.body());

        // Everything else can still change, and the order can still be paid
        assertEquals(200, send("PUT", path, admin, updateJson(coupon.code().toLowerCase())).statusCode());
        assertEquals(1, used(coupon));
        paymentService.markPaymentSuccessful(order);

        // A cancelled order still shows the code, so it stays fixed
        orderService.cancelOrder(user, order);
        assertEquals(409, send("PUT", path, admin, updateJson("NEW" + coupon.code())).statusCode());
    }

    @Test
    void codeOfAnUnusedCouponCanBeChanged() {
        CouponResponse coupon = createCoupon(5);

        couponService.updateCoupon(coupon.id(), update("NEW" + coupon.code()));

        assertEquals("NEW" + coupon.code(), couponService.getCoupon(coupon.id()).code());
    }

    @Test
    void adminChangesWaitForAnOrderAndKeepItsUse() throws Exception {
        CouponResponse coupon = createCoupon(5);
        addToCart(user, product, 1);

        List<CompletableFuture<Void>> changes =
                new TransactionTemplate(transactionManager).execute(status -> {
                    orderService.createOrder(user, coupon.code());
                    List<CompletableFuture<Void>> waiting = List.of(
                            CompletableFuture.runAsync(() -> couponService.deactivateCoupon(coupon.id())),
                            CompletableFuture.runAsync(() -> couponService.updateCoupon(
                                    coupon.id(), update("NEW" + coupon.code()))));
                    waiting.forEach(change -> assertThrows(TimeoutException.class,
                            () -> change.get(300, TimeUnit.MILLISECONDS)));
                    return waiting;
                });

        changes.get(0).get(10, TimeUnit.SECONDS);
        ExecutionException refused = assertThrows(ExecutionException.class,
                () -> changes.get(1).get(10, TimeUnit.SECONDS));
        assertInstanceOf(IllegalArgumentException.class, refused.getCause());
        assertEquals(1, used(coupon));
    }

    // ---------- Deadlocks ----------

    @Test
    void orderingPayingAndCancellingTogetherNeverDeadlock() throws Exception {
        Long second = createProduct(1000);
        for (int round = 0; round < 5; round++) {
            CouponResponse coupon = createCoupon(null);
            List<Runnable> work = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Long payer = customerWithCart(second);
                Long paid = orderService.createOrder(payer, coupon.code()).getId();
                startPayment(paid);
                work.add(() -> paymentService.markPaymentSuccessful(paid));

                Long canceller = customerWithCart(second);
                Long cancelled = orderService.createOrder(canceller, coupon.code()).getId();
                work.add(() -> orderService.cancelOrder(canceller, cancelled));

                Long expired = orderService.createOrder(customerWithCart(second), coupon.code()).getId();
                work.add(() -> orderService.cancelUnpaidOrder(expired));

                Long buyer = customerWithCart(second);
                work.add(() -> orderService.createOrder(buyer, coupon.code()));
            }

            assertEquals(List.of(), runTogether(work).stream().filter(e -> e != null).toList());
            // 2 paid and 2 new orders
            assertEquals(4, used(coupon));
        }
    }

    // ---------- Orders placed before uses were counted at checkout ----------

    @Test
    void oldPendingOrdersCannotMakeTheCountNegative() {
        CouponResponse coupon = createCoupon(5);
        Long cancelled = placeOrder(user, coupon);
        Long paid = placeOrder(user, coupon);
        startPayment(paid);
        jdbc.update("UPDATE coupons SET used_count = 0 WHERE id = ?", coupon.id());

        orderService.cancelOrder(user, cancelled);
        assertEquals(0, used(coupon));

        paymentService.markPaymentSuccessful(paid);
        assertEquals(0, used(coupon));
    }

    // ---------- Helpers ----------

    private void end(Long order, Ending ending) {
        switch (ending) {
            case CANCELLED -> orderService.cancelOrder(user, order);
            case EXPIRED -> orderService.cancelUnpaidOrder(order);
            case PAYMENT_FAILED -> paymentService.markPaymentFailed(order);
            case CANCELLED_AFTER_PAYMENT -> {
                paymentService.markPaymentSuccessful(order);
                orderService.cancelOrder(user, order);
            }
            case REFUNDED -> {
                paymentService.markPaymentSuccessful(order);
                paymentService.refundPayment(order);
            }
        }
    }

    /** Starts everything at the same moment and returns the exception, or null, of each. */
    private List<RuntimeException> runTogether(List<Runnable> work) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(work.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<RuntimeException>> futures = new ArrayList<>();
            for (Runnable task : work) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        task.run();
                        return null;
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            start.countDown();

            List<RuntimeException> results = new ArrayList<>();
            for (Future<RuntimeException> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private long succeeded(List<RuntimeException> results) {
        return results.stream().filter(e -> e == null).count();
    }

    private void assertLimitReached(HttpResponse<String> response) {
        assertEquals(409, response.statusCode(), response.body());
        assertTrue(response.body().contains("Coupon usage limit has been reached"), response.body());
    }

    private int used(CouponResponse coupon) {
        return couponService.getCoupon(coupon.id()).usedCount();
    }

    private int reserved(Long productId) {
        InventoryDto stock = inventoryService.getInventoryByProductId(productId);
        return stock.getReservedQuantity();
    }

    private CouponResponse createCoupon(Integer limit) {
        return couponService.createCoupon(new CreateCouponRequest(
                "C" + UUID.randomUUID().toString().substring(0, 8), null,
                DiscountType.PERCENTAGE, BigDecimal.TEN, null, null,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), limit));
    }

    private UpdateCouponRequest update(String code) {
        return new UpdateCouponRequest(code, null, DiscountType.PERCENTAGE, BigDecimal.TEN, null, null,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), 5, true);
    }

    private String updateJson(String code) {
        return ("{\"code\":\"%s\",\"discountType\":\"PERCENTAGE\",\"discountValue\":15,\"active\":true,"
                + "\"startDate\":\"2020-01-01T00:00:00\",\"expiryDate\":\"2099-01-01T00:00:00\"}")
                .formatted(code);
    }

    private User createUser(Role role) {
        User newUser = new User();
        newUser.setName("Test");
        newUser.setEmail(UUID.randomUUID() + "@example.com");
        newUser.setPassword("not-used");
        newUser.setRole(role);
        newUser.setStatus(UserStatus.ACTIVE);
        newUser = userRepository.save(newUser);

        Address address = new Address();
        address.setUser(newUser);
        address.setAddressLine1("Street 1");
        address.setCity("City");
        address.setState("State");
        address.setPostalCode("000000");
        address.setCountry("India");
        address.setAddressType("HOME");
        address.setIsDefault(true);
        addressRepository.save(address);

        cartService.createCart(newUser.getId());
        return newUser;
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

    private Long customerWithCart(Long secondProduct) {
        Long buyer = createUser(Role.CUSTOMER).getId();
        addToCart(buyer, product, 1);
        addToCart(buyer, secondProduct, 1);
        return buyer;
    }

    private void addToCart(Long buyer, Long productId, int quantity) {
        AddCartItemRequestDto request = new AddCartItemRequestDto();
        request.setProductId(productId);
        request.setQuantity(quantity);
        cartItemService.addItem(buyer, request);
    }

    private Long placeOrder(Long buyer, CouponResponse coupon) {
        addToCart(buyer, product, 1);
        return orderService.createOrder(buyer, coupon.code()).getId();
    }

    private void startPayment(Long order) {
        CreatePaymentRequestDto request = new CreatePaymentRequestDto();
        request.setMethod(PaymentMethod.UPI);
        paymentService.createPayment(order, request);
    }

    private HttpResponse<String> send(String method, String path, User sender, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:"
                        + environment.getProperty("local.server.port") + "/api" + path))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + jwtService.generateToken(new CustomUserDetails(sender)))
                .method(method, HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
