# Preflight transcript: followup

BT-09..BT-11: follow-up questions are resolved from earlier turns of the same session (BR-03).

Run: `run_7540f57d62da411a8d6e7d65017b8153`, 4 of 4 Inputs
Replies with a valid status line (BT-28): 4/4


## 1. Which region has the highest total revenue?

Spans: 5 (2 model calls), capture `complete`, agent time 38.7 s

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

Spans: 5 (2 model calls), capture `complete`, agent time 40.7 s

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

Spans: 0 (0 model calls), capture `['trace_topology_partial']`, agent time 0.0 s

```text
Status: FAILED
Answer: AskDB could not finish this question within 105 seconds, so no answer is given.
```


## 4. Now show the same revenue figure only for delivered orders.

Spans: 5 (2 model calls), capture `complete`, agent time 37.0 s

```text
Status: ANSWERED
Answer: The total revenue from delivered orders is $674,626.22. [numbers verified against the result]
SQL: SELECT SUM(total) AS total_revenue FROM orders WHERE status = 'delivered'
Result: 1 rows
total_revenue
674626.22
```

- tool `run_query` ok: `{'sql': "SELECT SUM(total) AS total_revenue FROM orders WHERE status = 'Delivered'"}`
- tool `make_chart` ok: `{'chart_type': 'table'}`
