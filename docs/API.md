# API reference

All 64 endpoints. For an overview of the project, see the [README](../README.md).

To try them out, open Swagger UI as described in [Run it locally](../README.md#run-it-locally).

## Access

- **Public:** no login needed.
- **Customer:** login needed, and customers can only use their own data. Admins are allowed too, unless a note says otherwise.
- **Admin:** admins only.

## Auth

| Method | URL | Access | Purpose |
|---|---|---|---|
| POST | `/api/auth/signup` | Public | Create a customer account |
| POST | `/api/auth/login` | Public | Get a JWT |

## Users and addresses

| Method | URL | Access | Purpose |
|---|---|---|---|
| GET | `/api/users/me` | Customer | See your own profile |
| GET | `/api/users` | Admin | List all users |
| GET | `/api/users/{id}` | Admin | See one user |
| DELETE | `/api/users/{id}` | Admin | Delete a user |
| POST | `/api/users/{userId}/addresses` | Customer | Add an address |
| GET | `/api/users/{userId}/addresses` | Customer | List addresses |
| GET | `/api/users/{userId}/addresses/{id}` | Customer | See one address |
| DELETE | `/api/users/{userId}/addresses/{id}` | Customer | Delete an address |

## Products, categories and stock

| Method | URL | Access | Purpose |
|---|---|---|---|
| GET | `/api/products` | Public | List products, with filters, sorting and paging |
| GET | `/api/products/search?name=` | Public | Search by name |
| GET | `/api/products/{id}` | Public | See one product |
| POST | `/api/products` | Admin | Create a product with its starting stock |
| PUT | `/api/products/{id}` | Admin | Edit a product, but not its stock |
| DELETE | `/api/products/{id}` | Admin | Delete a product |
| GET | `/api/categories` | Public | List categories |
| GET | `/api/categories/{id}` | Public | See one category |
| POST | `/api/categories` | Admin | Create a category |
| PUT | `/api/categories/{id}` | Admin | Edit a category |
| DELETE | `/api/categories/{id}` | Admin | Delete a category |
| GET | `/api/inventory/{productId}` | Customer | See the stock of any product |
| PUT | `/api/inventory/{productId}` | Admin | Set the stock, not below the reserved amount |

Optional parameters for `GET /api/products`: `name`, `categoryId`, `brand`, `minPrice`, `maxPrice`, `sortBy` (`id`, `name`, `price` or `brand`), `sortDir` (`asc` or `desc`), `page` (from 0) and `size` (1 to 50).

## Cart

| Method | URL | Access | Purpose |
|---|---|---|---|
| POST | `/api/users/{userId}/cart` | Customer | Create the cart, needed once before adding items |
| GET | `/api/users/{userId}/cart` | Customer | See the cart |
| DELETE | `/api/users/{userId}/cart` | Customer | Delete an empty cart |
| POST | `/api/users/{userId}/cart/items` | Customer | Add a product |
| GET | `/api/users/{userId}/cart/items` | Customer | List cart items |
| PUT | `/api/users/{userId}/cart/items/{itemId}` | Customer | Set the quantity |
| DELETE | `/api/users/{userId}/cart/items/{itemId}` | Customer | Remove an item |

## Coupons

| Method | URL | Access | Purpose |
|---|---|---|---|
| POST | `/api/coupons/apply` | Customer | Preview a discount, without using the coupon |
| POST | `/api/admin/coupons` | Admin | Create a coupon |
| GET | `/api/admin/coupons` | Admin | List coupons |
| GET | `/api/admin/coupons/{id}` | Admin | See one coupon |
| PUT | `/api/admin/coupons/{id}` | Admin | Edit a coupon |
| PATCH | `/api/admin/coupons/{id}/deactivate` | Admin | Turn a coupon off |

## Orders and payments

| Method | URL | Access | Purpose |
|---|---|---|---|
| POST | `/api/users/{userId}/orders` | Customer | Place an order from the cart, with an optional coupon |
| GET | `/api/users/{userId}/orders` | Customer * | List your orders |
| GET | `/api/users/{userId}/orders/{orderId}` | Customer * | See one order |
| PUT | `/api/users/{userId}/orders/{orderId}/cancel` | Customer * | Cancel an order |
| PUT | `/api/users/{userId}/orders/{orderId}/status?status=` | Admin | Move an order to its next status |
| GET | `/api/orders/{orderId}/items` | Customer | List the items of an order |
| POST | `/api/orders/{orderId}/payment` | Customer | Start a payment: `CARD`, `UPI`, `NET_BANKING` or `COD` |
| GET | `/api/orders/{orderId}/payment` | Customer | See the payment |
| POST | `/api/orders/{orderId}/payment/success` | Admin | Record a successful payment |
| POST | `/api/orders/{orderId}/payment/failed` | Admin | Record a failed payment |
| POST | `/api/orders/{orderId}/payment/refund` | Admin | Record a refund, before shipping only |

\* These always use the logged-in user's own orders, so admins cannot use them for other users.

## Reviews, wishlist and notifications

| Method | URL | Access | Purpose |
|---|---|---|---|
| POST | `/api/users/{userId}/products/{productId}/reviews` | Customer | Review a product you ordered |
| GET | `/api/users/{userId}/products/{productId}/reviews` | Customer | See all reviews of a product |
| DELETE | `/api/users/{userId}/products/{productId}/reviews/{reviewId}` | Customer | Delete your review |
| POST | `/api/users/{userId}/wishlist` | Customer | Create the wishlist, needed once before adding items |
| GET | `/api/users/{userId}/wishlist` | Customer | See the wishlist |
| DELETE | `/api/users/{userId}/wishlist` | Customer | Delete the wishlist and its items |
| POST | `/api/users/{userId}/wishlist/items/{productId}` | Customer | Add a product |
| GET | `/api/users/{userId}/wishlist/items` | Customer | List wishlist items |
| DELETE | `/api/users/{userId}/wishlist/items/{productId}` | Customer | Remove a product |
| GET | `/api/users/{userId}/notifications` | Customer | List notifications, newest first |
| PUT | `/api/users/{userId}/notifications/{notificationId}/read` | Customer | Mark one as read |
| PUT | `/api/users/{userId}/notifications/read-all` | Customer | Mark all as read |

## Admin

| Method | URL | Access | Purpose |
|---|---|---|---|
| GET | `/api/admin/dashboard` | Admin | Totals and revenue |
| GET | `/api/admin/inventory` | Admin | Stock of all products |
| GET | `/api/admin/orders` | Admin | All orders |
| GET | `/api/admin/users` | Admin | All users: id, name and email |
| PUT | `/api/admin/orders/{orderId}/status?status=` | Admin | Move an order to its next status |
