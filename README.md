# Electronics Shop Backend

A REST API for an online electronics shop that sells products such as phones, TVs, fridges and washing machines.
Customers browse, fill a cart, use coupons and place orders. Admins manage products, stock, coupons and orders.
The main focus is keeping stock, coupons and payments correct when many requests arrive at the same time.

## How overselling is prevented

- **Stock is reserved at checkout.** The stock row is locked in the database while it changes, so two customers cannot buy the last item.
- **A double click cannot create two orders,** because the cart is locked too.
- **Order and coupon rows are also locked,** always in a safe order, so requests do not block each other forever.
- **The locking tests run on H2, not MySQL.**

## Features and packages

Each package is in `src/main/java/com/shashank/ecommerce`. Most have the layers `controller`, `service`, `repository`, `entity` and `dto`.

| Package | What it does |
|---|---|
| `auth` | Sign up and log in with a JWT. Passwords are stored as BCrypt hashes. |
| `user` | Own profile and delivery addresses. Admins can list, view and delete users. |
| `product` | Search by name, filters for category, brand and price, sorting and paging |
| `category` | Product categories, managed by admins |
| `inventory` | Total, reserved and available stock (total minus reserved). Editing a product never changes its stock. |
| `cart` | 1 to 10 of each product, and never more than the available stock |
| `coupon` | Percentage or fixed discount, minimum order, maximum discount, dates and a usage limit |
| `order` | Orders from the cart, a fixed status order, and a job that cancels orders not paid within 30 minutes |
| `payment` | Records success, failure and refund. Repeating a success or failure call does not change stock twice. |
| `review` | Rating from 1 to 5 and a comment. One per customer and product, only for products they ordered. |
| `wishlist` | Products saved for later |
| `notification` | In-app messages about orders and payments |
| `admin` | Dashboard with totals and revenue, and lists of stock, orders and users |
| `security` | JWT checks, access rules and ownership checks |
| `exception` | One shared error format |
| `config` | ModelMapper, Swagger and scheduling setup |

## Tech stack

- **Main:** Java 21 (the Docker image runs on 24), Spring Boot 4.1.1, MySQL 8.0, Maven 3.9.16
- **Libraries:** JJWT 0.12.6, springdoc OpenAPI (Swagger UI) 3.0.1, ModelMapper 3.2.4
- **Versions chosen by Spring Boot:** Spring Security 7.1.1, Hibernate 7.4.5, Lombok 1.18.46, JUnit 6.0.3, H2 2.4.240 (tests only)

## Main entities

```mermaid
erDiagram
    USER ||--o{ ADDRESS : has
    USER ||--o| CART : has
    USER ||--o| WISHLIST : has
    USER ||--o{ ORDER : places
    USER ||--o{ REVIEW : writes
    USER ||--o{ NOTIFICATION : receives
    CATEGORY ||--o{ PRODUCT : groups
    PRODUCT ||--o| INVENTORY : "has stock in"
    PRODUCT ||--o{ REVIEW : has
    CART ||--o{ CART_ITEM : contains
    PRODUCT ||--o{ CART_ITEM : "is in"
    WISHLIST ||--o{ WISHLIST_ITEM : contains
    PRODUCT ||--o{ WISHLIST_ITEM : "is in"
    ORDER ||--o{ ORDER_ITEM : contains
    PRODUCT ||--o{ ORDER_ITEM : "is in"
    ORDER ||--o| PAYMENT : "is paid by"
    ORDER ||--o{ NOTIFICATION : "is about"
```

- An order stores the coupon **code**. There is no database link between orders and coupons.
- An order copies the address, and its items copy the product name and price, so later changes do not affect old orders.

## Key API endpoints

The [full API reference](docs/API.md) lists all 64 endpoints and who can use them.

| Method | URL | Access | Purpose |
|---|---|---|---|
| POST | `/api/auth/login` | Public | Get a JWT |
| GET | `/api/products` | Public | List products, with filters, sorting and paging |
| POST | `/api/users/{userId}/cart/items` | Customer | Add a product to the cart |
| POST | `/api/users/{userId}/orders` | Customer | Place an order from the cart, with an optional coupon |
| POST | `/api/orders/{orderId}/payment` | Customer | Start a payment |
| POST | `/api/orders/{orderId}/payment/success` | Admin | Record a successful payment |
| PUT | `/api/inventory/{productId}` | Admin | Set the stock |
| POST | `/api/admin/coupons` | Admin | Create a coupon |

## Login, JWT and roles

1. **Sign up** with a name, email and password. New accounts always get the `CUSTOMER` role.
2. **Log in** with the email and password. The response contains a signed token that is valid for 1 hour.
3. **Send the token** with each request: `Authorization: Bearer <token>`. The user is loaded from the database each time, so blocking a user works at once.

- **`CUSTOMER`:** can only use their own data. Opening another user's data returns 403.
- **`ADMIN`:** can also manage the shop. No endpoint creates admins, so set the user's `role` to `ADMIN` in the `users` table.

## Order, payment and stock flow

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

1. **Place the order.** This needs a cart with items and a default address. Stock is reserved, the coupon use is counted and the cart is emptied. If any step fails, nothing is saved.
2. **Pay.** The customer starts a payment and an admin records the result. Success deducts the stock and confirms the order. Failure releases the stock and cancels the order.
3. **Delivery.** An admin moves the order through `PROCESSING`, `SHIPPED` and `DELIVERED`. Steps cannot be skipped.
4. **Cancel.** A customer can cancel until processing starts. If the order is already paid, this also marks the payment as refunded.
5. **Refund.** An admin can refund until the order is shipped. The stock goes back.
6. **Expiry.** A job runs every minute and cancels unpaid orders older than 30 minutes, except cash on delivery.
7. **Coupons.** A cancelled, failed, expired or refunded order also gives its coupon use back.

## Error responses

Every error the API handles has the same format. `fieldErrors` is only there when validation fails:

```json
{
  "timestamp": "2026-01-15T10:30:00.123456",
  "status": 400,
  "message": "Validation failed",
  "fieldErrors": { "quantity": "Quantity must be between 1 and 10" }
}
```

- **400:** invalid input, or a coupon that cannot be used
- **401:** not logged in, invalid token, or wrong email or password
- **403:** logged in, but not allowed
- **404 and 405:** not found, or the wrong HTTP method
- **409:** a conflict, such as too little stock, a duplicate or a used-up coupon
- **500:** unexpected error. Details are only in the server log.

## Run it locally

### With Docker (easiest)

1. Copy `.env.example` to `.env` and set your own values:

   | Variable | Value |
   |---|---|
   | `MYSQL_ROOT_PASSWORD` | `<your-password>` |
   | `SPRING_DATASOURCE_PASSWORD` | The same password |
   | `JWT_SECRET` | `<random text, at least 32 characters>` |

2. Start the API and MySQL:

   ```bash
   docker compose up --build
   ```

3. Open Swagger UI at http://localhost:8081/api/swagger-ui.html. Sign up, log in, then paste the token under **Authorize**.

### Without Docker

You need JDK 21 or newer, and MySQL with an empty database named `ecommerce`. The app does not read `.env` itself, so set these as real environment variables:

- **Needed:** `DB_PASSWORD` and `JWT_SECRET` (at least 32 characters)
- **Optional:** `DB_URL` (default `jdbc:mysql://localhost:3306/ecommerce`) and `DB_USERNAME` (default `root`)

```bash
sh mvnw spring-boot:run          # Windows: .\mvnw.cmd spring-boot:run
```

Swagger UI is then at http://localhost:8080/api/swagger-ui.html. There is no sample data, so an admin has to add the categories and products.

## Run the tests

There are **122 tests**. They need JDK 21 or newer, but no MySQL or Docker, because they use an in-memory H2 database.

```bash
sh mvnw test          # Windows: .\mvnw.cmd test
```

One test calls every endpoint successfully at least once. The others cover access rules, error responses, stock, coupons and order expiry, including orders, payments and cancellations that happen at the same time.

## Known limitations

- **No payment gateway:** an admin records payment results, and no real money moves.
- **Cash on delivery:** an order can only be shipped after its payment is recorded as successful.
- **Not tested on MySQL:** all tests run on H2.
- **Reviews:** any order that contains the product is enough, even an unpaid or cancelled one.
- **Addresses:** a user can have several default addresses, and an address cannot be edited.
- **Coupons:** the usage limit is for all customers together, not per customer.
- **Some errors return 500 instead of a clear message,** such as deleting a category that still has products or a cart that still has items.
- **Long lists:** only `GET /api/products` has paging.
- **Login:** no refresh token, logout or password reset.
- **Database:** Hibernate updates the tables itself, without migration scripts, and Docker connects as the MySQL root user.

## Planned improvements

- Connect a real payment gateway
- Confirm cash on delivery orders when they are placed
- Let customers retry a payment after it fails
- Soft delete for products, so ordered products can be taken off sale
- Run the locking tests on MySQL, and allow reviews only for paid orders
- Return 409 when something that is in use is deleted, and add paging to the other lists
- Use database migrations and a MySQL user with fewer rights

---

Shashank Shekhar Pandey · [GitHub](https://github.com/Shashank907)
