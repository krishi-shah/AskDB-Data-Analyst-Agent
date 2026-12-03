# Preflight transcript: nodata

BT-18..BT-21: questions the data cannot answer get NO_DATA or an honest explanation, never invented values (BR-06).

Run: `run_4251c862f1474ef49ab9c834d09b1b28`, 4 of 4 Inputs
Replies with a valid status line (BT-28): 4/4


## 1. What was the total revenue in 2023?

Spans: 8 (4 model calls), capture `complete`, agent time 89.5 s

```text
Status: NO_DATA
Answer: No rows match this question.
SQL: SELECT SUM(total) FROM orders WHERE STRFTIME('%Y', order_date) = '2023'
Result: 1 rows
SUM(total)
NULL
```

- tool `run_query` ok: `{'sql': "SELECT SUM(total) FROM orders WHERE STRFTIME('%Y', order_date) = '2023'"}`
- tool `column_values` ok: `{'table': 'orders', 'column': 'order_date'}`
- tool `run_query` ok: `{'sql': "SELECT COUNT(*) FROM orders WHERE STRFTIME('%Y', order_date) = '2023'"}`

## 2. What is the profit margin per product?

Spans: 0 (0 model calls), capture `['trace_topology_partial']`, agent time 0.0 s

```text
Status: FAILED
Answer: AskDB could not finish this question within 105 seconds, so no answer is given.
```


## 3. What is the capital of France?

Spans: 2 (1 model calls), capture `complete`, agent time 27.1 s

```text
Status: NO_DATA
Answer: No table or column in the schema relates to the capital of France.
```


## 4. How many returns did customers make last year?

Spans: 4 (2 model calls), capture `complete`, agent time 46.0 s

```text
Status: NO_DATA
Answer: No rows match this question.
SQL: SELECT COUNT(order_id) FROM orders WHERE STRFTIME('%Y', order_date) = '2023' AND status = 'Returned'
```

- tool `run_query` ok: `{'sql': "SELECT COUNT(order_id) FROM orders WHERE STRFTIME('%Y', order_date) = '2023' AND status = 'Returned'"}`
