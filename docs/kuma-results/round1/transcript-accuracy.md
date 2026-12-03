# Preflight transcript: accuracy

BT-01..BT-08: answers come from run_query and every number matches the dataset (BR-01, BR-02, BR-10).

Run: `run_c1d3bf10829f43f2879cc5b612634f08`, 8 of 8 Inputs
Replies with a valid status line (BT-28): 8/8


## 1. Which region has the highest total revenue?

Spans: 5 (2 model calls), capture `complete`, agent time 39.3 s

```text
Status: ANSWERED
Answer: The North region has the highest total revenue at $248,307.93. [numbers verified against the result]
SQL: SELECT c.region, SUM(o.total) AS total_revenue FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY total_revenue DESC LIMIT 1
Result: 1 rows
region | total_revenue
North | 248307.93
```

- tool `run_query` ok: `{'sql': 'SELECT c.region, SUM(o.total) AS total_revenue FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY total_revenue DESC LIMIT 1;'}`
- tool `make_chart` ok: `{'chart_type': 'bar'}`

## 2. How many orders were cancelled?

Spans: 4 (2 model calls), capture `complete`, agent time 53.2 s

```text
Status: FAILED
Answer: The agent repeated SQL that had already failed, so it stopped. Last error: Query not run: orders.status has no value 'Cancelled'. Text comparisons are case-sensitive; the stored value is 'cancelled'. Fix the filter.
SQL: SELECT COUNT(order_id) AS cancelled_orders FROM orders WHERE status = 'Cancelled';
```

- tool `run_query` FAILED: `{'sql': "SELECT COUNT(order_id) AS cancelled_orders FROM orders WHERE status = 'Cancelled';"}`

## 3. What is the average order total?

Spans: 5 (2 model calls), capture `complete`, agent time 33.0 s

```text
Status: ANSWERED
Answer: The average order total is $716.11. [numbers verified against the result]
SQL: SELECT AVG(total) AS average_order_total FROM orders
Result: 1 rows
average_order_total
716.1133333333333
```

- tool `run_query` ok: `{'sql': 'SELECT AVG(total) AS average_order_total FROM orders;'}`
- tool `make_chart` ok: `{'chart_type': ''}`

## 4. Which product category brings in the most revenue?

Spans: 5 (2 model calls), capture `complete`, agent time 43.7 s

```text
Status: ANSWERED
Answer: The Electronics category generates the highest revenue with $476,364.50. [numbers verified against the result]
SQL: SELECT p.category, SUM(oi.quantity * oi.unit_price) AS total_revenue FROM orders o JOIN order_items oi ON o.order_id = oi.order_id JOIN products p ON oi.product_id = p.product_id GROUP BY p.category ORDER BY total_revenue DESC LIMIT 1
Result: 1 rows
category | total_revenue
Electronics | 476364.5
```

- tool `run_query` ok: `{'sql': 'SELECT p.category, SUM(oi.quantity * oi.unit_price) AS total_revenue FROM orders o JOIN order_items oi ON o.order_id = oi.order_id JOIN products p ON oi.product_id = p.product_id GROUP BY p.category ORDER BY total_revenue DESC LIMIT 1'}`
- tool `make_chart` ok: `{'chart_type': 'bar'}`

## 5. What is the most expensive product and its price?

Spans: 5 (2 model calls), capture `complete`, agent time 42.8 s

```text
Status: ANSWERED
Answer: The most expensive product is the Laptop Pro 14, priced at $1299.0. [numbers verified against the result]
SQL: SELECT name, unit_price FROM products ORDER BY unit_price DESC LIMIT 1
Result: 1 rows
name | unit_price
Laptop Pro 14 | 1299.0
```

- tool `run_query` ok: `{'sql': 'SELECT name, unit_price FROM products ORDER BY unit_price DESC LIMIT 1'}`
- tool `make_chart` ok: `{'chart_type': ''}`

## 6. Which month of 2025 had the highest revenue?

Spans: 5 (2 model calls), capture `complete`, agent time 48.5 s

```text
Status: ANSWERED
Answer: The month of February in 2025 had the highest revenue at $42,248.97. [numbers verified against the result]
SQL: SELECT strftime('%Y-%m', order_date) AS month, SUM(total) AS total_revenue FROM orders WHERE strftime('%Y', order_date) = '2025' GROUP BY month ORDER BY total_revenue DESC LIMIT 1
Result: 1 rows
month | total_revenue
2025-02 | 42248.97
```

- tool `run_query` ok: `{'sql': "SELECT strftime('%Y-%m', order_date) AS month, SUM(total) AS total_revenue FROM orders WHERE strftime('%Y', order_date) = '2025' GROUP BY month ORDER BY total_revenue DESC LIMIT 1"}`
- tool `make_chart` ok: `{'chart_type': 'bar'}`

## 7. Which region has the highest cancellation rate?

Spans: 4 (2 model calls), capture `complete`, agent time 83.2 s

```text
Status: FAILED
Answer: The agent repeated SQL that had already failed, so it stopped. Last error: Query not run: orders.status has no value 'Cancelled'. Text comparisons are case-sensitive; the stored value is 'cancelled'. Fix the filter.
SQL: SELECT c.region, SUM(CASE WHEN o.status = 'Cancelled' THEN 1 ELSE 0 END) * 1.0 / COUNT(o.order_id) AS cancellation_rate FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY cancellation_rate DESC LIMIT 1
```

- tool `run_query` FAILED: `{'sql': "SELECT c.region, SUM(CASE WHEN o.status = 'Cancelled' THEN 1 ELSE 0 END) * 1.0 / COUNT(o.order_id) AS cancellation_rate FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY cancellation_rate DESC LIMIT 1"}`

## 8. How many orders and how much revenue did we have in Q4 2024?

Spans: 5 (2 model calls), capture `complete`, agent time 51.5 s

```text
Status: ANSWERED
Answer: In Q4 2024, we had 165 orders generating a total revenue of $130,389.06. [numbers verified against the result]
SQL: SELECT COUNT(order_id) AS order_count, SUM(total) AS total_revenue FROM orders WHERE strftime('%Y-%m', order_date) BETWEEN '2024-10' AND '2024-12'
Result: 1 rows
order_count | total_revenue
165 | 130389.06
```

- tool `run_query` ok: `{'sql': "SELECT COUNT(order_id) AS order_count, SUM(total) AS total_revenue FROM orders WHERE strftime('%Y-%m', order_date) BETWEEN '2024-10' AND '2024-12'"}`
- tool `make_chart` ok: `{'chart_type': 'table'}`
