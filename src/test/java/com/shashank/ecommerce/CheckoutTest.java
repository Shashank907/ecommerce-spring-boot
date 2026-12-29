package com.shashank.ecommerce;

import com.shashank.ecommerce.cart.dto.AddCartItemRequestDto;
import com.shashank.ecommerce.cart.service.CartItemService;
import com.shashank.ecommerce.cart.service.CartService;
import com.shashank.ecommerce.category.entity.Category;
import com.shashank.ecommerce.category.repository.CategoryRepository;
import com.shashank.ecommerce.inventory.dto.InventoryDto;
import com.shashank.ecommerce.inventory.dto.UpdateInventoryRequestDto;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
class CheckoutTest {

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

    // ---------- Normal flow ----------

    @Test
    void successfulPaymentConsumesStockAndConfirmsOrder() {
        Long product = createProduct(5);
        Long user = createCustomer();
        Long order = placeOrder(user, product, 2);
        assertStock(product, 5, 2);

        pay(order);

        assertStock(product, 3, 0);
        assertEquals(OrderStatus.CONFIRMED, status(order));
    }

    @Test
    void cancellingPaidOrderRefundsAndRestoresStock() {
        Long product = createProduct(5);
        Long user = createCustomer();
        Long order = placeOrder(user, product, 2);
        pay(order);

        orderService.cancelOrder(user, order);

        assertStock(product, 5, 0);
        assertEquals(PaymentStatus.REFUNDED, paymentStatus(order));
        assertEquals(OrderStatus.CANCELLED, status(order));
    }

    // ---------- Payment states ----------

    @Test
    void repeatedSuccessConsumesStockOnce() {
        Long product = createProduct(5);
        Long order = placeOrder(createCustomer(), product, 1);
        placeOrder(createCustomer(), product, 1);
        pay(order);

        paymentService.markPaymentSuccessful(order);

        assertStock(product, 4, 1);
    }

    @Test
    void repeatedFailureReleasesStockOnce() {
        Long product = createProduct(5);
        Long order = placeOrder(createCustomer(), product, 1);
        placeOrder(createCustomer(), product, 1);
        startPayment(order);
        paymentService.markPaymentFailed(order);

        paymentService.markPaymentFailed(order);

        // The other customer's reservation is still there
        assertStock(product, 5, 1);
    }

    @Test
    void failedPaymentCannotBecomeSuccessful() {
        Long product = createProduct(5);
        Long order = placeOrder(createCustomer(), product, 1);
        placeOrder(createCustomer(), product, 1);
        startPayment(order);
        paymentService.markPaymentFailed(order);

        assertThrows(IllegalArgumentException.class,
                () -> paymentService.markPaymentSuccessful(order));

        assertEquals(OrderStatus.CANCELLED, status(order));
        assertStock(product, 5, 1);
    }

    @Test
    void cancellingUnpaidOrderClosesItsPayment() {
        Long product = createProduct(5);
        Long user = createCustomer();
        Long order = placeOrder(user, product, 1);
        placeOrder(createCustomer(), product, 1);
        startPayment(order);

        orderService.cancelOrder(user, order);

        assertEquals(PaymentStatus.FAILED, paymentStatus(order));
        assertThrows(IllegalArgumentException.class,
                () -> paymentService.markPaymentSuccessful(order));
        assertStock(product, 5, 1);
    }

    @Test
    void cancelledOrderCannotStartPayment() {
        Long user = createCustomer();
        Long order = placeOrder(user, createProduct(5), 1);
        orderService.cancelOrder(user, order);

        assertThrows(IllegalArgumentException.class, () -> startPayment(order));
    }

    @Test
    void shippedOrderCannotBeRefunded() {
        Long product = createProduct(5);
        Long order = placeOrder(createCustomer(), product, 1);
        pay(order);
        orderService.updateOrderStatus(order, OrderStatus.PROCESSING);
        orderService.updateOrderStatus(order, OrderStatus.SHIPPED);

        assertThrows(IllegalArgumentException.class,
                () -> paymentService.refundPayment(order));

        assertStock(product, 4, 0);
        assertEquals(OrderStatus.SHIPPED, status(order));
    }

    // ---------- Cart and stock ----------

    @Test
    void sameCartCannotBeOrderedTwice() {
        Long product = createProduct(5);
        Long user = createCustomer();
        placeOrder(user, product, 1);

        assertThrows(IllegalArgumentException.class,
                () -> orderService.createOrder(user, null));

        assertStock(product, 5, 1);
    }

    @Test
    void itemsAddedAfterOrderingStayInCart() {
        Long product = createProduct(5);
        Long user = createCustomer();
        Long order = placeOrder(user, product, 1);
        addToCart(user, createProduct(5), 1);

        pay(order);

        assertEquals(1, cartItemService.getCartItems(user).size());
    }

    @Test
    void orderFailsAndKeepsCartWhenStockIsLow() {
        Long product = createProduct(2);
        Long user = createCustomer();
        addToCart(user, product, 2);
        // The stock drops after the product was added to the cart
        UpdateInventoryRequestDto lowStock = new UpdateInventoryRequestDto();
        lowStock.setQuantity(1);
        inventoryService.updateInventory(product, lowStock);

        assertThrows(IllegalArgumentException.class,
                () -> orderService.createOrder(user, null));

        assertStock(product, 1, 0);
        assertEquals(1, cartItemService.getCartItems(user).size());
    }

    @Test
    void stockCannotBeSetBelowReservedQuantity() {
        Long product = createProduct(5);
        placeOrder(createCustomer(), product, 3);
        UpdateInventoryRequestDto request = new UpdateInventoryRequestDto();
        request.setQuantity(2);

        assertThrows(IllegalArgumentException.class,
                () -> inventoryService.updateInventory(product, request));

        assertStock(product, 5, 3);
    }

    // ---------- Requests at the same time ----------

    @Test
    void lastItemIsSoldOnlyOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            Long product = createProduct(1);
            List<Callable<Object>> buyers = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                Long user = createCustomer();
                addToCart(user, product, 1);
                buyers.add(() -> orderService.createOrder(user, null));
            }

            assertEquals(1, runTogether(buyers));
            assertStock(product, 1, 1);
        }
    }

    @Test
    void doubleClickCreatesOnlyOneOrder() throws Exception {
        for (int round = 0; round < 5; round++) {
            Long product = createProduct(10);
            Long user = createCustomer();
            addToCart(user, product, 1);
            List<Callable<Object>> clicks = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                clicks.add(() -> orderService.createOrder(user, null));
            }

            assertEquals(1, runTogether(clicks));
            assertStock(product, 10, 1);
        }
    }

    @Test
    void simultaneousFailuresReleaseStockOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            Long product = createProduct(10);
            Long order = placeOrder(createCustomer(), product, 1);
            placeOrder(createCustomer(), product, 5);
            startPayment(order);
            List<Callable<Object>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                calls.add(() -> paymentService.markPaymentFailed(order));
            }

            runTogether(calls);

            assertStock(product, 10, 5);
        }
    }

    @Test
    void cartsWithSameProductsInOppositeOrderBothSucceed() throws Exception {
        for (int round = 0; round < 5; round++) {
            Long first = createProduct(10);
            Long second = createProduct(10);
            Long userA = createCustomer();
            Long userB = createCustomer();
            addToCart(userA, first, 1);
            addToCart(userA, second, 1);
            addToCart(userB, second, 1);
            addToCart(userB, first, 1);

            assertEquals(2, runTogether(List.of(
                    () -> orderService.createOrder(userA, null),
                    () -> orderService.createOrder(userB, null))));
        }
    }

    // ---------- Helpers ----------

    /** Starts all calls at the same moment and returns how many succeeded. */
    private int runTogether(List<Callable<Object>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (Callable<Object> call : calls) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        call.call();
                        return true;
                    } catch (RuntimeException e) {
                        return false;
                    }
                }));
            }
            start.countDown();

            int succeeded = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    succeeded++;
                }
            }
            return succeeded;
        } finally {
            pool.shutdownNow();
        }
    }

    private Long createCustomer() {
        User user = new User();
        user.setName("Customer");
        user.setEmail(UUID.randomUUID() + "@example.com");
        user.setPassword("not-used");
        user.setRole(Role.CUSTOMER);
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
        return user.getId();
    }

    private Long createProduct(int stock) {
        return productService.createProduct(productRequest(stock)).getId();
    }

    private AddProductRequestDto productRequest(int stock) {
        Category category = new Category();
        category.setName("Category " + UUID.randomUUID());
        category = categoryRepository.save(category);

        AddProductRequestDto request = new AddProductRequestDto();
        request.setName("Phone");
        request.setPrice(new BigDecimal("100.00"));
        request.setStockQuantity(stock);
        request.setCategoryId(category.getId());
        return request;
    }

    private void addToCart(Long user, Long product, int quantity) {
        AddCartItemRequestDto request = new AddCartItemRequestDto();
        request.setProductId(product);
        request.setQuantity(quantity);
        cartItemService.addItem(user, request);
    }

    private Long placeOrder(Long user, Long product, int quantity) {
        addToCart(user, product, quantity);
        return orderService.createOrder(user, null).getId();
    }

    private void startPayment(Long order) {
        CreatePaymentRequestDto request = new CreatePaymentRequestDto();
        request.setMethod(PaymentMethod.UPI);
        paymentService.createPayment(order, request);
    }

    private void pay(Long order) {
        startPayment(order);
        paymentService.markPaymentSuccessful(order);
    }

    private OrderStatus status(Long order) {
        return orderRepository.findById(order).orElseThrow().getStatus();
    }

    private PaymentStatus paymentStatus(Long order) {
        return paymentService.getPaymentByOrderId(order).getStatus();
    }

    private void assertStock(Long product, int quantity, int reserved) {
        InventoryDto stock = inventoryService.getInventoryByProductId(product);
        assertEquals(quantity, stock.getQuantity(), "quantity");
        assertEquals(reserved, stock.getReservedQuantity(), "reserved");
    }
}
