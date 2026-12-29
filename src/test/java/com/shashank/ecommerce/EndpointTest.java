package com.shashank.ecommerce;

import com.jayway.jsonpath.JsonPath;
import com.shashank.ecommerce.user.entity.Role;
import com.shashank.ecommerce.user.entity.User;
import com.shashank.ecommerce.user.entity.UserStatus;
import com.shashank.ecommerce.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Calls every endpoint over real HTTP, with real JWT logins.
 * Fails if a controller endpoint exists that this test never calls successfully.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:endpoints;MODE=MySQL")
@ActiveProfiles("test")
class EndpointTest {

    private static final String PASSWORD = "secret123";

    @Autowired private Environment environment;
    @Autowired private UserRepository userRepository;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private final HttpClient http = HttpClient.newHttpClient();
    private final Set<String> succeeded = new TreeSet<>();
    private final List<String> failures = new ArrayList<>();

    private String admin;
    private String customer;
    private String other;
    private int customerId;
    private int category;
    private int product;

    @Test
    void everyEndpointWorks() {
        auth();
        catalogue();
        addresses();
        cart();
        wishlist();
        coupons();
        paidOrder();
        cancelledFailedAndRefundedOrders();
        reviews();
        notifications();
        admin();
        accessControl();
        publicCatalogue();
        catalogueChangesNeedAdmin();
        blockedUser();
        deletions();

        System.out.println("Endpoints that succeeded: " + succeeded.size());
        assertEquals(List.of(), failures);
        Set<String> missed = allEndpoints();
        missed.removeAll(succeeded);
        assertTrue(missed.isEmpty(), "Endpoints never called successfully: " + missed);
    }

    private void auth() {
        customerId = signup("customer@example.com");
        signup("other@example.com");
        int adminId = signup("admin@example.com");
        // Sign-up only creates customers, so promote the admin in the database
        User user = userRepository.findById((long) adminId).orElseThrow();
        user.setRole(Role.ADMIN);
        userRepository.save(user);

        customer = login("customer@example.com");
        other = login("other@example.com");
        admin = login("admin@example.com");

        String account = "{\"name\":\"A\",\"email\":\"%s\",\"password\":\"%s\"}";
        call(409, "POST", "/auth/signup", null, account.formatted("customer@example.com", PASSWORD));
        call(400, "POST", "/auth/signup", null, account.formatted("not-an-email", "123"));
        call(400, "POST", "/auth/login", null, "{}");
    }

    private void catalogue() {
        category = id(call(201, "POST", "/categories", admin, "{\"name\":\"Phones\"}"));
        call(409, "POST", "/categories", admin, "{\"name\":\"Phones\"}");
        call(400, "POST", "/categories", admin, "{\"name\":\"\"}");
        check("category list", 1, read(call(200, "GET", "/categories", customer, null), "$.length()"));
        call(200, "GET", "/categories/{id}", customer, null, category);
        call(404, "GET", "/categories/{id}", customer, null, 9999);
        check("category name", "Mobiles", read(call(200, "PUT", "/categories/{id}", admin,
                "{\"name\":\"Mobiles\"}", category), "$.name"));

        product = createProduct("Pixel", 100, 10);
        createProduct("Galaxy", 300, 10);
        call(400, "POST", "/products", admin, "{\"name\":\"X\",\"price\":-1}");
        call(404, "POST", "/products", admin, productBody("Lost", 1, 1, 9999));
        call(200, "GET", "/products/{id}", customer, null, product);
        call(404, "GET", "/products/{id}", customer, null, 9999);

        String all = call(200, "GET", "/products?sortBy=price&sortDir=desc&page=0&size=1", customer, null);
        check("sorted first product", "Galaxy", read(all, "$.content[0].name"));
        check("page size", 1, read(all, "$.content.length()"));
        String filtered = call(200, "GET", "/products?name=pix&brand=Acme&minPrice=50&maxPrice=150&categoryId="
                + category, customer, null);
        check("filtered products", List.of("Pixel"), read(filtered, "$.content[*].name"));
        check("search", List.of("Galaxy"),
                read(call(200, "GET", "/products/search?name=gal", customer, null), "$[*].name"));
        check("stock not changed by an edit", 10, read(call(200, "PUT", "/products/{id}", admin,
                productBody("Pixel", 100, 20, category), product), "$.stockQuantity"));

        call(200, "PUT", "/inventory/{productId}", admin, "{\"quantity\":50}", product);
        call(400, "PUT", "/inventory/{productId}", admin, "{\"quantity\":-1}", product);
        call(404, "GET", "/inventory/{productId}", customer, null, 9999);
        checkStock(50, 0);
    }

    private void addresses() {
        String path = "/users/{userId}/addresses";
        String body = "{\"addressLine1\":\"Street 1\",\"city\":\"Pune\",\"state\":\"MH\",\"postalCode\":\"411001\","
                + "\"country\":\"India\",\"addressType\":\"HOME\",\"isDefault\":%s}";
        call(201, "POST", path, customer, body.formatted(true), customerId);
        int extra = id(call(201, "POST", path, customer, body.formatted(false), customerId));
        call(400, "POST", path, customer, "{}", customerId);
        check("address list", 2, read(call(200, "GET", path, customer, null, customerId), "$.length()"));
        call(200, "GET", path + "/{id}", customer, null, customerId, extra);
        call(204, "DELETE", path + "/{id}", customer, null, customerId, extra);
        call(404, "GET", path + "/{id}", customer, null, customerId, extra);
    }

    private void cart() {
        String path = "/users/{userId}/cart";
        call(404, "GET", path, customer, null, customerId);
        call(201, "POST", path, customer, null, customerId);
        call(409, "POST", path, customer, null, customerId);
        call(200, "GET", path, customer, null, customerId);
        call(204, "DELETE", path, customer, null, customerId);
        call(201, "POST", path, customer, null, customerId);
        call(409, "POST", "/users/{userId}/orders", customer, "{}", customerId); // empty cart

        int item = addToCart(1);
        check("same item", item, addToCart(2));
        String items = call(200, "GET", path + "/items", customer, null, customerId);
        check("merged quantity", List.of(3), read(items, "$[*].quantity"));
        check("subtotal", 300.0, ((Number) read(items, "$[0].subtotal")).doubleValue());
        call(400, "POST", path + "/items", customer, "{\"productId\":1,\"quantity\":0}", customerId);
        call(404, "POST", path + "/items", customer, "{\"productId\":9999,\"quantity\":1}", customerId);
        check("set quantity", 5, read(call(200, "PUT", path + "/items/{itemId}", customer,
                "{\"quantity\":5}", customerId, item), "$.quantity"));
        call(204, "DELETE", path + "/items/{itemId}", customer, null, customerId, item);
        call(404, "DELETE", path + "/items/{itemId}", customer, null, customerId, item);
    }

    private void wishlist() {
        String path = "/users/{userId}/wishlist";
        call(201, "POST", path, customer, null, customerId);
        call(409, "POST", path, customer, null, customerId);
        call(200, "GET", path, customer, null, customerId);
        call(201, "POST", path + "/items/{productId}", customer, null, customerId, product);
        call(409, "POST", path + "/items/{productId}", customer, null, customerId, product);
        check("wishlist items", 1,
                read(call(200, "GET", path + "/items", customer, null, customerId), "$.length()"));
        call(204, "DELETE", path + "/items/{productId}", customer, null, customerId, product);
        call(404, "DELETE", path + "/items/{productId}", customer, null, customerId, product);
        call(201, "POST", path + "/items/{productId}", customer, null, customerId, product);
        call(204, "DELETE", path, customer, null, customerId);
        call(404, "GET", path, customer, null, customerId);
    }

    private void coupons() {
        String path = "/admin/coupons";
        int coupon = id(call(201, "POST", path, admin, couponBody("SAVE10", 10)));
        int unused = id(call(201, "POST", path, admin, couponBody("OLD", 5)));
        call(400, "POST", path, admin, "{}");
        check("coupon list", 2, read(call(200, "GET", path, admin, null), "$.length()"));
        call(200, "GET", path + "/{id}", admin, null, coupon);
        check("updated coupon", 20.0, ((Number) read(call(200, "PUT", path + "/{id}", admin,
                couponBody("SAVE10", 20), coupon), "$.discountValue")).doubleValue());
        call(204, "PATCH", path + "/{id}/deactivate", admin, null, unused);
        check("coupon inactive", false,
                read(call(200, "GET", path + "/{id}", admin, null, unused), "$.active"));
        String applied = call(200, "POST", "/coupons/apply", customer, "{\"code\":\"save10\",\"orderAmount\":200}");
        check("price after coupon", 160.0, ((Number) read(applied, "$.finalAmount")).doubleValue());
        call(400, "POST", "/coupons/apply", customer, "{}");
    }

    private void paidOrder() {
        addToCart(2);
        String created = call(201, "POST", "/users/{userId}/orders", customer,
                "{\"couponCode\":\"SAVE10\"}", customerId);
        int order = id(created);
        check("order total", 160.0, ((Number) read(created, "$.totalAmount")).doubleValue());
        checkStock(50, 2);
        call(409, "PUT", "/inventory/{productId}", admin, "{\"quantity\":1}", product); // below reserved
        call(200, "GET", "/users/{userId}/orders", customer, null, customerId);
        call(404, "GET", "/users/{userId}/orders/{orderId}", customer, null, customerId, 9999);
        check("order items", List.of(2),
                read(call(200, "GET", "/orders/{orderId}/items", customer, null, order), "$[*].quantity"));
        call(409, "PUT", "/admin/orders/{orderId}/status?status=PROCESSING", admin, null, order); // unpaid

        call(404, "GET", "/orders/{orderId}/payment", customer, null, order);
        call(400, "POST", "/orders/{orderId}/payment", customer, "{}", order);
        startPayment(order);
        call(409, "POST", "/orders/{orderId}/payment", customer, "{\"method\":\"UPI\"}", order);
        check("payment", "PENDING",
                read(call(200, "GET", "/orders/{orderId}/payment", customer, null, order), "$.status"));
        call(200, "POST", "/orders/{orderId}/payment/success", admin, null, order);
        call(200, "POST", "/orders/{orderId}/payment/success", admin, null, order); // repeat is harmless
        checkStock(48, 0);
        checkOrder(order, "CONFIRMED");

        call(409, "PUT", "/admin/orders/{orderId}/status?status=DELIVERED", admin, null, order);
        call(204, "PUT", "/admin/orders/{orderId}/status?status=PROCESSING", admin, null, order);
        call(204, "PUT", "/users/{userId}/orders/{orderId}/status?status=SHIPPED", admin, null, customerId, order);
        call(409, "PUT", "/users/{userId}/orders/{orderId}/cancel", customer, null, customerId, order);
        call(409, "POST", "/orders/{orderId}/payment/refund", admin, null, order);
        call(204, "PUT", "/admin/orders/{orderId}/status?status=DELIVERED", admin, null, order);
        checkOrder(order, "DELIVERED");

        // Another customer must not see any of it
        call(403, "GET", "/orders/{orderId}/items", other, null, order);
        call(403, "GET", "/orders/{orderId}/payment", other, null, order);
        call(403, "GET", "/users/{userId}/orders/{orderId}", other, null, customerId, order);
        call(403, "POST", "/orders/{orderId}/payment/success", customer, null, order);
        call(403, "PUT", "/users/{userId}/orders/{orderId}/status?status=SHIPPED", customer, null, customerId, order);
    }

    private void cancelledFailedAndRefundedOrders() {
        int cancelled = placeOrder();
        call(204, "PUT", "/users/{userId}/orders/{orderId}/cancel", customer, null, customerId, cancelled);
        call(409, "PUT", "/users/{userId}/orders/{orderId}/cancel", customer, null, customerId, cancelled);
        checkOrder(cancelled, "CANCELLED");

        int failed = placeOrder();
        startPayment(failed);
        call(200, "POST", "/orders/{orderId}/payment/failed", admin, null, failed);
        call(409, "POST", "/orders/{orderId}/payment/success", admin, null, failed);
        checkOrder(failed, "CANCELLED");

        int refunded = placeOrder();
        startPayment(refunded);
        call(200, "POST", "/orders/{orderId}/payment/success", admin, null, refunded);
        checkStock(47, 0);
        call(200, "POST", "/orders/{orderId}/payment/refund", admin, null, refunded);
        checkOrder(refunded, "CANCELLED");
        checkStock(48, 0);
    }

    private void reviews() {
        String path = "/users/{userId}/products/{productId}/reviews";
        call(400, "POST", path, customer, "{\"rating\":6}", customerId, product);
        int review = id(call(201, "POST", path, customer, "{\"rating\":5}", customerId, product));
        call(409, "POST", path, customer, "{\"rating\":4}", customerId, product);
        check("reviews", 1, read(call(200, "GET", path, customer, null, customerId, product), "$.length()"));
        call(204, "DELETE", path + "/{reviewId}", customer, null, customerId, product, review);
        call(404, "DELETE", path + "/{reviewId}", customer, null, customerId, product, review);
    }

    private void notifications() {
        String path = "/users/{userId}/notifications";
        int first = read(call(200, "GET", path, customer, null, customerId), "$[0].id");
        call(204, "PUT", path + "/{notificationId}/read", customer, null, customerId, first);
        check("read notifications", 1, ((List<?>) read(
                call(200, "GET", path, customer, null, customerId), "$[?(@.read==true)]")).size());
        call(404, "PUT", path + "/{notificationId}/read", customer, null, customerId, 9999);
        call(204, "PUT", path + "/read-all", customer, null, customerId);
        check("unread notifications", 0, ((List<?>) read(
                call(200, "GET", path, customer, null, customerId), "$[?(@.read==false)]")).size());
    }

    private void admin() {
        String dashboard = call(200, "GET", "/admin/dashboard", admin, null);
        check("dashboard orders", 4, read(dashboard, "$.totalOrders"));
        check("dashboard revenue", 160.0, ((Number) read(dashboard, "$.totalRevenue")).doubleValue());
        check("admin inventory", 2, read(call(200, "GET", "/admin/inventory", admin, null), "$.length()"));
        check("admin orders", 4, read(call(200, "GET", "/admin/orders", admin, null), "$.length()"));
        check("admin users", 3, read(call(200, "GET", "/admin/users", admin, null), "$.length()"));
        String users = call(200, "GET", "/users", admin, null);
        check("users", 3, read(users, "$.length()"));
        check("password hidden", false, users.toLowerCase().contains("password"));
        call(200, "GET", "/users/{id}", admin, null, customerId);
        call(404, "GET", "/users/{id}", admin, null, 9999);
        check("own profile", customerId, id(call(200, "GET", "/users/me", customer, null)));
    }

    /** Without a token everything but /auth and catalogue GETs is 401; customers get 403 on admin endpoints and other users' data. */
    private void accessControl() {
        for (String endpoint : allEndpoints()) {
            String[] parts = endpoint.split(" ");
            String path = parts[1].replace("{userId}", "" + customerId).replaceAll("\\{\\w+}", "1");
            boolean publicGet = parts[0].equals("GET") && path.matches("/(products|categories).*");
            if (!path.startsWith("/auth/") && !publicGet) {
                call(401, parts[0], path, null, null);
                call(401, parts[0], path, "invalid-token", null);
            }
            boolean catalogueChange = !parts[0].equals("GET")
                    && path.matches("/(products|categories|inventory).*");
            boolean ownProfile = endpoint.equals("GET /users/me");
            if (path.startsWith("/admin/") || (path.startsWith("/users") && !ownProfile) || catalogueChange) {
                call(403, parts[0], path, other, null);
            }
        }
    }

    /** Anyone can browse; a bad token is treated the same as no token. */
    private void publicCatalogue() {
        for (String token : new String[]{null, "invalid-token"}) {
            call(200, "GET", "/products", token, null);
            call(200, "GET", "/products/{id}", token, null, product);
            call(200, "GET", "/products/search?name=pix", token, null);
            call(200, "GET", "/categories", token, null);
            call(200, "GET", "/categories/{id}", token, null, category);
        }
    }

    /** Uses valid bodies and real ids, so only the security rules can reject these requests. */
    private void catalogueChangesNeedAdmin() {
        String productJson = productBody("Hacked", 1, 1, category);
        String categoryJson = "{\"name\":\"Hacked\"}";
        String[] tokens = {null, customer};
        int[] statuses = {401, 403};
        for (int i = 0; i < tokens.length; i++) {
            call(statuses[i], "POST", "/products", tokens[i], productJson);
            call(statuses[i], "POST", "/categories", tokens[i], categoryJson);
            for (String method : List.of("PUT", "PATCH", "DELETE")) {
                call(statuses[i], method, "/products/{id}", tokens[i], productJson, product);
                call(statuses[i], method, "/categories/{id}", tokens[i], categoryJson, category);
            }
        }
    }

    /** Blocking a user makes the token they already have stop working. */
    private void blockedUser() {
        call(200, "GET", "/inventory/{productId}", other, null, product);

        User user = userRepository.findByEmail("other@example.com").orElseThrow();
        user.setStatus(UserStatus.BLOCKED);
        userRepository.save(user);

        call(401, "GET", "/inventory/{productId}", other, null, product);
        call(200, "GET", "/products", other, null);
    }

    private void deletions() {
        int spareCategory = id(call(201, "POST", "/categories", admin, "{\"name\":\"Spare\"}"));
        call(204, "DELETE", "/categories/{id}", admin, null, spareCategory);
        call(404, "GET", "/categories/{id}", admin, null, spareCategory);
        int spareProduct = createProduct("Spare", 1, 1);
        call(204, "DELETE", "/products/{id}", admin, null, spareProduct);
        call(404, "GET", "/products/{id}", admin, null, spareProduct);
        int spareUser = signup("spare@example.com");
        call(204, "DELETE", "/users/{id}", admin, null, spareUser);
        call(404, "GET", "/users/{id}", admin, null, spareUser);
    }

    // ---------- Helpers ----------

    private int signup(String email) {
        return id(call(201, "POST", "/auth/signup", null,
                "{\"name\":\"Test\",\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)));
    }

    private String login(String email) {
        return read(call(200, "POST", "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)), "$.token");
    }

    private int createProduct(String name, int price, int stock) {
        return id(call(201, "POST", "/products", admin, productBody(name, price, stock, category)));
    }

    private String productBody(String name, int price, int stock, int categoryId) {
        return "{\"name\":\"%s\",\"price\":%d,\"stockQuantity\":%d,\"brand\":\"Acme\",\"categoryId\":%d}"
                .formatted(name, price, stock, categoryId);
    }

    private String couponBody(String code, int percent) {
        return ("{\"code\":\"%s\",\"discountType\":\"PERCENTAGE\",\"discountValue\":%d,\"active\":true,"
                + "\"startDate\":\"2020-01-01T00:00:00\",\"expiryDate\":\"2099-01-01T00:00:00\"}")
                .formatted(code, percent);
    }

    private int addToCart(int quantity) {
        return id(call(201, "POST", "/users/{userId}/cart/items", customer,
                "{\"productId\":%d,\"quantity\":%d}".formatted(product, quantity), customerId));
    }

    private int placeOrder() {
        addToCart(1);
        return id(call(201, "POST", "/users/{userId}/orders", customer, "{}", customerId));
    }

    private void startPayment(int order) {
        call(201, "POST", "/orders/{orderId}/payment", customer, "{\"method\":\"UPI\"}", order);
    }

    private void checkOrder(int order, String status) {
        check("order " + order, status, read(call(200, "GET", "/users/{userId}/orders/{orderId}",
                customer, null, customerId, order), "$.status"));
    }

    private void checkStock(int quantity, int reserved) {
        String stock = call(200, "GET", "/inventory/{productId}", customer, null, product);
        check("stock", quantity, read(stock, "$.quantity"));
        check("reserved stock", reserved, read(stock, "$.reservedQuantity"));
    }

    private void check(String what, Object expected, Object actual) {
        if (!expected.equals(actual)) {
            failures.add(what + ": expected " + expected + " but got " + actual);
        }
    }

    private int id(String body) {
        return read(body, "$.id");
    }

    private <T> T read(String body, String path) {
        return JsonPath.read(body, path);
    }

    /** Sends a request, records a failure if the status is unexpected, and returns the body. */
    private String call(int expected, String method, String template, String token, String body, Object... ids) {
        String path = template;
        for (Object id : ids) {
            path = path.replaceFirst("\\{\\w+}", id.toString());
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:"
                        + environment.getProperty("local.server.port") + "/api" + path))
                .header("Content-Type", "application/json")
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        HttpResponse<String> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(method + " " + path, e);
        }
        if (response.statusCode() != expected) {
            failures.add(method + " " + path + ": expected " + expected + " but got "
                    + response.statusCode() + " " + response.body());
        } else if (expected < 300) {
            succeeded.add(method + " " + template.replaceAll("\\?.*", ""));
        }
        return response.body();
    }

    private Set<String> allEndpoints() {
        Set<String> endpoints = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            if (handler.getBeanType().getName().startsWith("com.shashank")) {
                info.getMethodsCondition().getMethods().forEach(method ->
                        info.getPatternValues().forEach(path -> endpoints.add(method + " " + path)));
            }
        });
        return endpoints;
    }
}
