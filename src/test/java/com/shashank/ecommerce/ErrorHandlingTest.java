package com.shashank.ecommerce;

import com.jayway.jsonpath.JsonPath;
import com.shashank.ecommerce.auth.dto.LoginRequest;
import com.shashank.ecommerce.auth.dto.SignupRequest;
import com.shashank.ecommerce.category.service.CategoryService;
import com.shashank.ecommerce.security.CustomUserDetails;
import com.shashank.ecommerce.security.CustomUserDetailsService;
import com.shashank.ecommerce.security.JwtService;
import com.shashank.ecommerce.user.entity.Role;
import com.shashank.ecommerce.user.entity.User;
import com.shashank.ecommerce.user.entity.UserStatus;
import com.shashank.ecommerce.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

/** Errors must have the right status code, one shared format, and never leak details or secrets. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:errors;MODE=MySQL")
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ErrorHandlingTest {

    private static final String PASSWORD = "Correct-secret-1";
    private static final String LOGIN_FAILED = "Invalid email or password";
    private static final String UNEXPECTED = "An unexpected error occurred";

    @Autowired private Environment environment;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private UserRepository userRepository;
    @MockitoSpyBean private CategoryService categoryService;
    @MockitoSpyBean private CustomUserDetailsService userDetailsService;

    private final HttpClient http = HttpClient.newHttpClient();

    private User customer;
    private String customerToken;
    private String adminToken;

    @BeforeEach
    void createUsers() {
        customer = createUser(Role.CUSTOMER, UserStatus.ACTIVE);
        customerToken = token(customer);
        adminToken = token(createUser(Role.ADMIN, UserStatus.ACTIVE));
    }

    // ---------- Login ----------

    @Test
    void correctLoginStillWorks() throws Exception {
        assertEquals(200, login(customer.getEmail(), PASSWORD).statusCode());
    }

    @Test
    void wrongPasswordUnknownEmailAndBlockedUserLookTheSame() throws Exception {
        User blocked = createUser(Role.CUSTOMER, UserStatus.BLOCKED);

        assertError(401, LOGIN_FAILED, login(customer.getEmail(), "wrong-password"));
        assertError(401, LOGIN_FAILED, login("nobody@example.com", PASSWORD));
        assertError(401, LOGIN_FAILED, login(blocked.getEmail(), PASSWORD));
        assertError(401, LOGIN_FAILED, login(blocked.getEmail(), "wrong-password"));
    }

    @Test
    void serverProblemDuringLoginIsNotReportedAsWrongPassword() throws Exception {
        doThrow(new IllegalStateException("database is down"))
                .when(userDetailsService).loadUserByUsername(anyString());

        assertError(500, UNEXPECTED, login(customer.getEmail(), PASSWORD));
    }

    // ---------- 400 ----------

    @ParameterizedTest
    @ValueSource(strings = {
            "/products/abc",
            "/products?page=abc",
            "/products?minPrice=abc",
            "/products/search"
    })
    void badOrMissingParametersAre400(String path) throws Exception {
        assertError(400, null, send("GET", path, null, null));
    }

    @ParameterizedTest
    @CsvSource({
            "sortBy=category, sortBy",
            "sortBy=bogus, sortBy",
            "sortBy=ID, sortBy",
            "page=-1, page",
            "size=0, size",
            "size=-5, size",
            "size=51, size"
    })
    void invalidPagingAndSortingAre400(String query, String field) throws Exception {
        assertFieldErrors(Set.of(field), send("GET", "/products?" + query, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "sortBy=id", "sortBy=name", "sortBy=price", "sortBy=brand&sortDir=desc",
            "sortBy=", "page=0&size=1", "page=3&size=50"
    })
    void validPagingAndSortingStillWork(String query) throws Exception {
        assertEquals(200, send("GET", "/products?" + query, null, null).statusCode());
    }

    @Test
    void unreadableBodiesAndUnknownEnumValuesAre400() throws Exception {
        assertError(400, null, send("POST", "/auth/login", null, "{bad"));
        assertError(400, null, send("POST", "/auth/login", null, null));
        assertError(400, null, send("PUT", "/admin/orders/1/status?status=BOGUS", adminToken, null));
        assertError(400, null, send("POST", "/orders/1/payment", adminToken, "{\"method\":\"BITCOIN\"}"));
    }

    @Test
    void valuesTooLongForTheDatabaseAre400() throws Exception {
        assertFieldErrors(Set.of("phone"), signup(PASSWORD, "1".repeat(16)));
        assertEquals(201, signup(PASSWORD, "1".repeat(15)).statusCode());

        String address = "{\"addressLine1\":\"x\",\"city\":\"x\",\"state\":\"x\",\"postalCode\":\"1\","
                + "\"country\":\"x\",\"addressType\":\"%s\"}";
        String path = "/users/" + customer.getId() + "/addresses";
        assertFieldErrors(Set.of("addressType"),
                send("POST", path, customerToken, address.formatted("A".repeat(21))));
        assertEquals(201, send("POST", path, customerToken, address.formatted("A".repeat(20))).statusCode());

        String category = send("POST", "/categories", adminToken,
                "{\"name\":\"%s\"}".formatted(UUID.randomUUID())).body();
        int categoryId = JsonPath.read(category, "$.id");
        String product = "{\"name\":\"Phone\",\"price\":%s,\"stockQuantity\":1,\"categoryId\":" + categoryId + "}";
        assertFieldErrors(Set.of("price"),
                send("POST", "/products", adminToken, product.formatted("10000000000")));
        assertEquals(201,
                send("POST", "/products", adminToken, product.formatted("9999999999.99")).statusCode());
    }

    @Test
    void passwordOver72BytesIs400() throws Exception {
        assertFieldErrors(Set.of("password"), signup("a".repeat(73), "1"));
        // 25 characters, but 75 bytes
        assertFieldErrors(Set.of("password"), signup("\u20ac".repeat(25), "1"));
        assertEquals(201, signup("a".repeat(72), "1").statusCode());
    }

    @Test
    void validationErrorsUseTheSharedFormat() throws Exception {
        assertFieldErrors(Set.of("email", "password"), send("POST", "/auth/login", null, "{}"));
    }

    // ---------- Coupons ----------

    @Test
    void couponErrorsHaveTheRightStatus() throws Exception {
        String code = "C" + UUID.randomUUID().toString().substring(0, 8);
        assertEquals(201, send("POST", "/admin/coupons", adminToken, coupon(code, 10)).statusCode());

        assertError(409, null, send("POST", "/admin/coupons", adminToken, coupon(code, 10)));
        assertError(400, null, send("POST", "/admin/coupons", adminToken, coupon(code + "X", 101)));
        assertError(404, null, send("GET", "/admin/coupons/9999", adminToken, null));
        assertError(400, "Invalid coupon code",
                send("POST", "/coupons/apply", customerToken, "{\"code\":\"NOPE\",\"orderAmount\":100}"));
    }

    // ---------- 401, 403, 404, 405, 409 ----------

    @Test
    void otherErrorsUseTheSharedFormat() throws Exception {
        assertError(401, "Authentication required", send("GET", "/admin/dashboard", null, null));
        assertError(403, "Access denied", send("GET", "/admin/dashboard", customerToken, null));
        assertError(404, null, send("GET", "/products/9999", null, null));
        assertError(404, null, send("GET", "/nothing", customerToken, null));
        assertError(409, "Email already registered", send("POST", "/auth/signup", null,
                "{\"name\":\"T\",\"email\":\"%s\",\"password\":\"%s\"}".formatted(customer.getEmail(), PASSWORD)));
    }

    @Test
    void unsupportedMethodIs405AndListsAllowedMethods() throws Exception {
        HttpResponse<String> response = send("PATCH", "/products/1", adminToken, "{}");

        assertError(405, null, response);
        assertTrue(response.headers().firstValue("Allow").orElse("").contains("PUT"));
    }

    // ---------- Logging ----------

    @Test
    void unexpectedErrorIsLoggedButHiddenFromTheClient(CapturedOutput output) throws Exception {
        doThrow(new IllegalStateException("internal detail", new RuntimeException("root cause")))
                .when(categoryService).getAllCategories();

        HttpResponse<String> response = send("GET", "/categories", customerToken, null);

        assertError(500, UNEXPECTED, response);
        assertFalse(response.body().contains("internal detail"));
        assertTrue(output.getAll().contains("java.lang.IllegalStateException: internal detail"));
        assertTrue(output.getAll().contains("Caused by: java.lang.RuntimeException: root cause"));
        assertTrue(output.getAll().contains("\tat com.shashank.ecommerce.category.controller.CategoryController"));
        assertFalse(output.getAll().contains(customerToken));
    }

    @Test
    void passwordsAndTokensAreNotLogged(CapturedOutput output) throws Exception {
        login(customer.getEmail(), "wrong-secret-9");
        signup("Sh0r!", "1");
        send("POST", "/auth/login", null, "{\"password\":\"broken-secret-9\"");
        String token = JsonPath.read(login(customer.getEmail(), PASSWORD).body(), "$.token");
        send("GET", "/nothing", token, null);

        for (String secret : Set.of("wrong-secret-9", "Sh0r!", "broken-secret-9", PASSWORD, token)) {
            assertFalse(output.getAll().contains(secret));
        }
    }

    @Test
    void passwordsAreLeftOutWhenObjectsArePrinted() {
        LoginRequest login = new LoginRequest();
        login.setPassword(PASSWORD);
        SignupRequest signup = new SignupRequest();
        signup.setPassword(PASSWORD);

        assertFalse(login.toString().contains(PASSWORD));
        assertFalse(signup.toString().contains(PASSWORD));
        assertFalse(customer.toString().contains(customer.getPassword()));
    }

    // ---------- Helpers ----------

    /** Checks the shared format. A null message means any non-empty message. */
    private void assertError(int status, String message, HttpResponse<String> response) {
        assertEquals(status, response.statusCode(), response.body());
        Map<String, Object> body = JsonPath.read(response.body(), "$");
        assertEquals(Set.of("timestamp", "status", "message"), body.keySet());
        assertEquals(status, body.get("status"));
        assertFalse(body.get("message").toString().isBlank());
        if (message != null) {
            assertEquals(message, body.get("message"));
        }
    }

    private void assertFieldErrors(Set<String> fields, HttpResponse<String> response) {
        assertEquals(400, response.statusCode(), response.body());
        Map<String, Object> body = JsonPath.read(response.body(), "$");
        assertEquals(Set.of("timestamp", "status", "message", "fieldErrors"), body.keySet());
        assertEquals(400, body.get("status"));
        assertEquals(fields, ((Map<?, ?>) body.get("fieldErrors")).keySet());
    }

    private User createUser(Role role, UserStatus status) {
        User user = new User();
        user.setName("Test");
        user.setEmail(UUID.randomUUID() + "@example.com");
        user.setPassword(passwordEncoder.encode(PASSWORD));
        user.setRole(role);
        user.setStatus(status);
        return userRepository.save(user);
    }

    private String token(User user) {
        return jwtService.generateToken(new CustomUserDetails(user));
    }

    private String coupon(String code, int percent) {
        return ("{\"code\":\"%s\",\"discountType\":\"PERCENTAGE\",\"discountValue\":%d,"
                + "\"startDate\":\"2020-01-01T00:00:00\",\"expiryDate\":\"2099-01-01T00:00:00\"}")
                .formatted(code, percent);
    }

    private HttpResponse<String> login(String email, String password) throws Exception {
        return send("POST", "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password));
    }

    private HttpResponse<String> signup(String password, String phone) throws Exception {
        return send("POST", "/auth/signup", null,
                "{\"name\":\"T\",\"email\":\"%s@example.com\",\"password\":\"%s\",\"phone\":\"%s\"}"
                        .formatted(UUID.randomUUID(), password, phone));
    }

    private HttpResponse<String> send(String method, String path, String token, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:"
                        + environment.getProperty("local.server.port") + "/api" + path))
                .header("Content-Type", "application/json")
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
