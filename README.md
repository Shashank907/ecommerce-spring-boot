# E-Commerce Backend

A REST API for an online shop: customers browse products, fill a cart, use coupons, place orders and track payments, while admins manage the catalogue, stock and orders.
The focus is on keeping stock, coupons and payments correct when many requests arrive at the same time.

**Tech stack:** Java 21, Spring Boot 4.1, Spring Security with JWT, Spring Data JPA / Hibernate, MySQL 8, Maven, Docker Compose, Swagger / OpenAPI, JUnit 5

## Main features

- **Overselling protection:** checkout reserves stock under a database row lock, so two customers cannot buy the last item.
- **Unpaid order expiry:** a scheduled job cancels orders left unpaid for 30 minutes and releases their stock. Cash on delivery orders are kept.
- **Coupon limits:** a use is counted when the order is placed, also under a row lock. It is given back if the order is cancelled, expires, fails payment or is refunded.
- **Safe payments:** repeating a success or failure call does not change stock twice, and a refund restores it.
- **Access control:** customer and admin roles, and customers can only open their own data.
- **Clear errors:** one JSON error format, with a message for each invalid field.
- **Also included:** product search, filters and paging, reviews, wishlist, addresses and in-app notifications.

## How checkout works

```mermaid
flowchart TD
    A[Cart] -->|Place order| B{Enough stock?}
    B -->|No| C[Order refused, cart kept]
    B -->|Yes| D[Stock reserved<br/>Order PENDING]
    D --> E{Payment result}
    E -->|Success| F[Reserved stock deducted<br/>Order CONFIRMED]
    E -->|Failed, cancelled or unpaid for 30 min| G[Reservation released<br/>Order CANCELLED]
    F --> H[PROCESSING, SHIPPED, DELIVERED]
    F -->|Refund before shipping| I[Stock restored<br/>Order CANCELLED]
```

## Run it locally

You need Docker with Docker Compose.

1. Copy `.env.example` to `.env` and set your own values:

   | Variable | Value |
   |---|---|
   | `MYSQL_ROOT_PASSWORD` | A password for the MySQL container |
   | `SPRING_DATASOURCE_PASSWORD` | The same password |
   | `JWT_SECRET` | Random text, at least 32 characters |

2. Start the API and MySQL:

   ```bash
   docker compose up --build
   ```

3. Open Swagger UI at http://localhost:8081/api/swagger-ui.html. Sign up, log in, then paste the token under **Authorize**.

New accounts are customers. To make one an admin, set its `role` to `ADMIN` in the `users` table.

## Run the tests

There are **122 tests**, including checkouts, payments and cancellations running at the same time. They need JDK 21 or newer, but no database or Docker.

```bash
sh mvnw test          # Windows: .\mvnw.cmd test
```

## Main API endpoints

All paths start with `/api`. Swagger UI has the full list.

| Method | Path | What it does | Access |
|---|---|---|---|
| POST | `/auth/signup`, `/auth/login` | Create an account, get a token | Public |
| GET | `/users/me` | See your own profile | Any logged-in user |
| GET | `/products`, `/products/{id}` | Browse products | Public |
| POST | `/users/{userId}/cart/items` | Add to cart | Customer |
| PUT | `/users/{userId}/cart/items/{itemId}` | Set the quantity of a cart item | Customer |
| POST | `/users/{userId}/orders` | Place an order, with an optional coupon | Customer |
| PUT | `/users/{userId}/orders/{orderId}/cancel` | Cancel an order | Customer |
| POST | `/orders/{orderId}/payment` | Start a payment | Customer |
| POST | `/orders/{orderId}/payment/success`, `/failed`, `/refund` | Record the payment result | Admin |
| PUT | `/inventory/{productId}` | Set stock | Admin |
| PUT | `/admin/orders/{orderId}/status` | Move an order forward | Admin |
| POST | `/admin/coupons` | Create a coupon | Admin |

## Known limitations

- **No payment gateway yet:** an admin records payment results through the API, and no real money moves.
- **Tests run on H2, not MySQL:** the row locking has not been tested on MySQL yet.

## Author

Shashank Shekhar Pandey · [GitHub](https://github.com/Shashank907)
