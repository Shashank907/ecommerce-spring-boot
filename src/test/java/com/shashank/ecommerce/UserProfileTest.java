package com.shashank.ecommerce;

import com.jayway.jsonpath.JsonPath;
import com.shashank.ecommerce.security.CustomUserDetails;
import com.shashank.ecommerce.security.JwtService;
import com.shashank.ecommerce.user.entity.Role;
import com.shashank.ecommerce.user.entity.User;
import com.shashank.ecommerce.user.entity.UserStatus;
import com.shashank.ecommerce.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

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

/** GET /users/me returns the logged-in user's own profile. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:userprofile;MODE=MySQL")
@ActiveProfiles("test")
class UserProfileTest {

    private static final String PASSWORD_HASH = "stored-password-hash";

    @Autowired private Environment environment;
    @Autowired private JwtService jwtService;
    @Autowired private UserRepository userRepository;

    private final HttpClient http = HttpClient.newHttpClient();

    private User customer;
    private User admin;

    @BeforeEach
    void createUsers() {
        customer = createUser(Role.CUSTOMER);
        admin = createUser(Role.ADMIN);
    }

    // ---------- Own profile ----------

    @ParameterizedTest
    @EnumSource(Role.class)
    void everyRoleSeesTheirOwnProfile(Role role) throws Exception {
        User user = role == Role.ADMIN ? admin : customer;

        HttpResponse<String> response = send("GET", "/users/me", user);

        assertEquals(200, response.statusCode(), response.body());
        Map<String, Object> profile = JsonPath.read(response.body(), "$");
        assertEquals(user.getId().intValue(), profile.get("id"));
        assertEquals(user.getName(), profile.get("name"));
        assertEquals(user.getEmail(), profile.get("email"));
        assertEquals(user.getPhone(), profile.get("phone"));
        assertEquals(role.name(), profile.get("role"));
        assertEquals("ACTIVE", profile.get("status"));
    }

    @Test
    void userComesFromTheTokenAndNotFromAParameter() throws Exception {
        HttpResponse<String> response = send("GET",
                "/users/me?id=%1$d&userId=%1$d".formatted(admin.getId()), customer);

        assertEquals(200, response.statusCode(), response.body());
        assertEquals(customer.getId().intValue(), JsonPath.<Integer>read(response.body(), "$.id"));
    }

    @Test
    void passwordIsNeverReturned() throws Exception {
        String body = send("GET", "/users/me", customer).body();

        assertEquals(Set.of("id", "name", "email", "phone", "role", "status",
                "createdAt", "updatedAt"), JsonPath.<Map<String, Object>>read(body, "$").keySet());
        assertFalse(body.contains(PASSWORD_HASH), body);
    }

    // ---------- Login is required ----------

    @Test
    void notLoggedInIs401() throws Exception {
        HttpResponse<String> response = send("GET", "/users/me", null);

        assertEquals(401, response.statusCode(), response.body());
        Map<String, Object> error = JsonPath.read(response.body(), "$");
        assertEquals(Set.of("timestamp", "status", "message"), error.keySet());
        assertEquals(401, error.get("status"));
    }

    // ---------- Other user endpoints stay admin only ----------

    @Test
    void customersCannotUseTheOtherUserEndpoints() throws Exception {
        for (String path : new String[]{"/users", "/users/" + admin.getId(), "/users/" + customer.getId()}) {
            assertEquals(403, send("GET", path, customer).statusCode(), path);
        }
        // Only GET is open for /users/me
        assertEquals(403, send("DELETE", "/users/me", customer).statusCode());
        assertEquals(403, send("DELETE", "/users/" + customer.getId(), customer).statusCode());
        assertTrue(userRepository.existsById(customer.getId()));
    }

    @Test
    void adminsCanStillUseTheOtherUserEndpoints() throws Exception {
        assertEquals(200, send("GET", "/users", admin).statusCode());

        HttpResponse<String> response = send("GET", "/users/" + customer.getId(), admin);
        assertEquals(200, response.statusCode(), response.body());
        assertEquals(customer.getId().intValue(), JsonPath.<Integer>read(response.body(), "$.id"));
    }

    // ---------- Helpers ----------

    private User createUser(Role role) {
        User user = new User();
        user.setName("Test " + role);
        user.setEmail(UUID.randomUUID() + "@example.com");
        user.setPassword(PASSWORD_HASH);
        user.setPhone("5550100");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        return userRepository.save(user);
    }

    private HttpResponse<String> send(String method, String path, User loggedIn) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:"
                        + environment.getProperty("local.server.port") + "/api" + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (loggedIn != null) {
            request.header("Authorization",
                    "Bearer " + jwtService.generateToken(new CustomUserDetails(loggedIn)));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
