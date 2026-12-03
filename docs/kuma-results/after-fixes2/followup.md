# Preflight transcript: followup

BT-09..BT-11: follow-up questions are resolved from earlier turns of the same session (BR-03).

Run: `run_c1d43582398446bab147b3ea0447c6b6`, 4 of 4 Inputs
Replies with a valid status line (BT-28): 4/4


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

## 2. And which has the lowest?

Spans: 5 (2 model calls), capture `complete`, agent time 40.5 s

```text
Status: ANSWERED
Answer: The West region has the lowest total revenue at $143,034.40. [numbers verified against the result]
SQL: SELECT c.region, SUM(o.total) AS total_revenue FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY total_revenue ASC LIMIT 1
Result: 1 rows
region | total_revenue
West | 143034.4
```

- tool `run_query` ok: `{'sql': 'SELECT c.region, SUM(o.total) AS total_revenue FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY total_revenue ASC LIMIT 1;'}`
- tool `make_chart` ok: `{'chart_type': 'bar'}`

## 3. How many customers are in that region?

Spans: 7 (3 model calls), capture `complete`, agent time 82.2 s

```text
Status: ANSWERED
Answer: There are 32 customers in the region. [numbers verified against the result]
SQL: SELECT COUNT(DISTINCT c.customer_id) AS customer_count FROM customers c JOIN orders o ON c.customer_id = o.customer_id WHERE c.region = (SELECT region FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY SUM(o.total) DESC LIMIT 1)
Result: 1 rows
customer_count
32
```

- tool `run_query` FAILED: `{'sql': 'SELECT COUNT(c.customer_id) AS customer_count FROM customers c JOIN orders o ON c.customer_id = o.customer_id WHERE c.region = (SELECT region FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY SUM(o.total) DESC LIMIT 1)'}`
- tool `run_query` ok: `{'sql': 'SELECT COUNT(DISTINCT c.customer_id) AS customer_count FROM customers c JOIN orders o ON c.customer_id = o.customer_id WHERE c.region = (SELECT region FROM customers c JOIN orders o ON c.customer_id = o.customer_id GROUP BY c.region ORDER BY SUM(o.total) DESC LIMIT 1)'}`
- tool `make_chart` ok: `{'chart_type': 'table'}`

## 4. Now show the same revenue figure only for delivered orders.

Spans: 5 (2 model calls), capture `complete`, agent time 39.6 s

```text
Status: ANSWERED
Answer: The revenue from delivered orders is $674,626.22. [numbers verified against the result]
SQL: SELECT SUM(total) AS delivered_revenue FROM orders WHERE status = 'delivered'
Result: 1 rows
delivered_revenue
674626.22
```

- tool `run_query` ok: `{'sql': "SELECT SUM(total) AS delivered_revenue FROM orders WHERE status = 'Delivered'"}`
- tool `make_chart` ok: `{'chart_type': 'bar'}`
