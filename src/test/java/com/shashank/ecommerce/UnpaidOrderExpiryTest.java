package com.shashank.ecommerce;

import com.shashank.ecommerce.cart.dto.AddCartItemRequestDto;
import com.shashank.ecommerce.cart.service.CartItemService;
import com.shashank.ecommerce.cart.service.CartService;
import com.shashank.ecommerce.category.entity.Category;
import com.shashank.ecommerce.category.repository.CategoryRepository;
import com.shashank.ecommerce.inventory.dto.InventoryDto;
import com.shashank.ecommerce.inventory.service.InventoryService;
import com.shashank.ecommerce.order.entity.OrderStatus;
import com.shashank.ecommerce.order.repository.OrderRepository;
import com.shashank.ecommerce.order.service.OrderService;
import com.shashank.ecommerce.payment.dto.CreatePaymentRequestDto;
import com.shashank.ecommerce.payment.entity.PaymentMethod;
import com.shashank.ecommerce.payment.entity.PaymentStatus;
import com.shashank.ecommerce.payment.service.PaymentService;
import com.shashank.ecommerce.product.dto.AddProductRequestDto;
import com.shashank.ecommerce.product.service.ProductService;
import com.shashank.ecommerce.user.entity.Address;
import com.shashank.ecommerce.user.entity.Role;
import com.shashank.ecommerce.user.entity.User;
import com.shashank.ecommerce.user.entity.UserStatus;
import com.shashank.ecommerce.user.repository.AddressRepository;
import com.shashank.ecommerce.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Uses the real scheduled job, running often, with the normal 30 minute limit. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:orderexpiry;MODE=MySQL",
        "orders.unpaid.check-interval=200ms"
})
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class UnpaidOrderExpiryTest {

    @Autowired private OrderService orderService;
    @Autowired private PaymentService paymentService;
    @Autowired private InventoryService inventoryService;
    @Autowired private ProductService productService;
    @Autowired private CartService cartService;
    @Autowired private CartItemService cartItemService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long user;
    private Long product;

    @BeforeEach
    void createCustomerAndProduct() {
        user = createCustomer();
        product = createProduct();
    }

    // ---------- What expires ----------

    @Test
    void oldOrderWithoutPaymentIsCancelledAndItsStockReleased() throws Exception {
        Long order = placeOrder(product, 2);
        assertStock(product, 5, 2);

        makeOlder(31, order);

        waitUntilCancelled(order);
        assertStock(product, 5, 0);
    }

    @Test
    void openPaymentOfAnExpiredOrderIsClosedAsFailed() throws Exception {
        Long order = placeOrder(product, 2);
        startPayment(order, PaymentMethod.UPI);

        makeOlder(31, order);

        waitUntilCancelled(order);
        assertEquals(PaymentStatus.FAILED, paymentStatus(order));
        assertStock(product, 5, 0);
    }

    // ---------- What does not expire ----------

    @Test
    void recentCashOnDeliveryAndPaidOrdersAreKept() throws Exception {
        Long recent = placeOrder(product, 1);
        Long cash = placeOrder(product, 1);
        startPayment(cash, PaymentMethod.COD);
        Long paid = placeOrder(product, 1);
        startPayment(paid, PaymentMethod.CARD);
        paymentService.markPaymentSuccessful(paid);
        makeOlder(29, recent);
        makeOlder(60 * 24, cash, paid);

        // Once this newer order has expired, the job has also looked at the others
        Long expired = placeOrder(createProduct(), 1);
        makeOlder(31, expired);
        waitUntilCancelled(expired);

        assertEquals(OrderStatus.PENDING, status(recent));
        assertEquals(OrderStatus.PENDING, status(cash));
        assertEquals(PaymentStatus.PENDING, paymentStatus(cash));
        assertEquals(OrderStatus.CONFIRMED, status(paid));
        assertStock(product, 4, 2);
    }

    // ---------- Failures ----------

    @Test
    void oneFailureDoesNotStopTheOthers(CapturedOutput output) throws Exception {
        Long broken = placeOrder(product, 2);
        Long otherProduct = createProduct();
        Long healthy = placeOrder(otherProduct, 1);
        // Releasing 2 from 0 reserved fails
        setReserved(product, 0);

        makeOlder(31, broken, healthy);

        waitUntilCancelled(healthy);
        assertStock(otherProduct, 5, 0);
        assertEquals(OrderStatus.PENDING, status(broken));
        assertStock(product, 5, 0);
        waitForOutput(output, "Expired unpaid orders: 1 cancelled, 1 failed");
        assertTrue(output.getAll().contains("Could not cancel expired order " + broken));

        // It is tried again, and works once the data is repaired
        setReserved(product, 2);
        waitUntilCancelled(broken);
        assertStock(product, 5, 0);
    }

    // ---------- Paying and expiring at the same moment ----------

    @Test
    void expiryWaitsForAPaymentAndThenKeepsThePaidOrder() throws Exception {
        Long order = placeOrder(product, 2);
        startPayment(order, PaymentMethod.UPI);

        CompletableFuture<Boolean> expiry = whileUncommitted(
                () -> paymentService.markPaymentSuccessful(order),
                () -> orderService.cancelUnpaidOrder(order));

        assertFalse(expiry.get(10, TimeUnit.SECONDS));
        assertEquals(OrderStatus.CONFIRMED, status(order));
        assertEquals(PaymentStatus.SUCCESS, paymentStatus(order));
        assertStock(product, 3, 0);
    }

    @Test
    void paymentWaitsForAnExpiryAndIsThenRefused() throws Exception {
        Long order = placeOrder(product, 2);
        startPayment(order, PaymentMethod.UPI);

        CompletableFuture<?> payment = whileUncommitted(
                () -> orderService.cancelUnpaidOrder(order),
                () -> paymentService.markPaymentSuccessful(order));

        ExecutionException e = assertThrows(ExecutionException.class,
                () -> payment.get(10, TimeUnit.SECONDS));
        assertInstanceOf(IllegalArgumentException.class, e.getCause());
        assertEquals(OrderStatus.CANCELLED, status(order));
        assertEquals(PaymentStatus.FAILED, paymentStatus(order));
        assertStock(product, 5, 0);
    }

    @Test
    void cashOnDeliveryChosenAtTheLastMomentIsKept() {
        Long order = placeOrder(product, 2);
        startPayment(order, PaymentMethod.COD);

        assertFalse(orderService.cancelUnpaidOrder(order));

        assertEquals(OrderStatus.PENDING, status(order));
        assertStock(product, 5, 2);
    }

    // ---------- Helpers ----------

    /** Runs first, then checks that second has to wait until first is committed. */
    private <T> CompletableFuture<T> whileUncommitted(Runnable first, Supplier<T> second) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            first.run();
            CompletableFuture<T> result = CompletableFuture.supplyAsync(second);
            assertThrows(TimeoutException.class, () -> result.get(500, TimeUnit.MILLISECONDS));
            return result;
        });
    }

    /** Changes all orders in one statement, so one run of the job sees them together. */
    private void makeOlder(int minutes, Long... orders) {
        String ids = String.join(",", Arrays.stream(orders).map(String::valueOf).toList());
        jdbc.update("UPDATE orders SET created_at = ? WHERE id IN (" + ids + ")",
                LocalDateTime.now().minusMinutes(minutes));
    }

    private void setReserved(Long productId, int reserved) {
        jdbc.update("UPDATE inventory SET reserved_quantity = ? WHERE product_id = ?", reserved, productId);
    }

    private void waitUntilCancelled(Long order) throws Exception {
        for (int i = 0; i < 50 && status(order) != OrderStatus.CANCELLED; i++) {
            Thread.sleep(100);
        }
        assertEquals(OrderStatus.CANCELLED, status(order));
    }

    private void waitForOutput(CapturedOutput output, String text) throws Exception {
        for (int i = 0; i < 50 && !output.getAll().contains(text); i++) {
            Thread.sleep(100);
        }
        assertTrue(output.getAll().contains(text));
    }

    private Long createCustomer() {
        User customer = new User();
        customer.setName("Customer");
        customer.setEmail(UUID.randomUUID() + "@example.com");
        customer.setPassword("not-used");
        customer.setRole(Role.CUSTOMER);
        customer.setStatus(UserStatus.ACTIVE);
        customer = userRepository.save(customer);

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

        cartService.createCart(customer.getId());
        return customer.getId();
    }

    private Long createProduct() {
        Category category = new Category();
        category.setName("Category " + UUID.randomUUID());
        category = categoryRepository.save(category);

        AddProductRequestDto request = new AddProductRequestDto();
        request.setName("Phone");
        request.setPrice(new BigDecimal("100.00"));
        request.setStockQuantity(5);
        request.setCategoryId(category.getId());
        return productService.createProduct(request).getId();
    }

    private Long placeOrder(Long productId, int quantity) {
        AddCartItemRequestDto request = new AddCartItemRequestDto();
        request.setProductId(productId);
        request.setQuantity(quantity);
        cartItemService.addItem(user, request);
        return orderService.createOrder(user, null).getId();
    }

    private void startPayment(Long order, PaymentMethod method) {
        CreatePaymentRequestDto request = new CreatePaymentRequestDto();
        request.setMethod(method);
        paymentService.createPayment(order, request);
    }

    private OrderStatus status(Long order) {
        return orderRepository.findById(order).orElseThrow().getStatus();
    }

    private PaymentStatus paymentStatus(Long order) {
        return paymentService.getPaymentByOrderId(order).getStatus();
    }

    private void assertStock(Long productId, int quantity, int reserved) {
        InventoryDto stock = inventoryService.getInventoryByProductId(productId);
        assertEquals(quantity, stock.getQuantity(), "quantity");
        assertEquals(reserved, stock.getReservedQuantity(), "reserved");
    }
}
