package com.dati.mcp.domain.service;

import com.dati.db.analysis.SqlAnalyzer;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.server.pojo.JoinCheck;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Duplicate-count check for free SQL")
class JoinDuplicateCheckTest {

    /** orders and payments belong to customers; items belong to orders and name a product. */
    private static final List<TableRelationDraft> RELATIONS = List.of(
        relation("orders", "customer_id", "customers", "id", "MANY_TO_ONE"),
        relation("payments", "customer_id", "customers", "id", "MANY_TO_ONE"),
        relation("items", "order_id", "orders", "id", "MANY_TO_ONE"),
        relation("items", "product_id", "products", "id", "MANY_TO_ONE"));

    private static TableRelationDraft relation(String fact, String factColumn, String dimension,
                                               String dimensionColumn, String cardinality) {
        return new TableRelationDraft("subject", fact, "ds", "shop", fact, factColumn, dimension, "ds", "shop",
            dimension, dimensionColumn, cardinality, null, 1);
    }

    private static JoinCheck check(String sql) {
        return check(sql, RELATIONS);
    }

    private static JoinCheck check(String sql, List<TableRelationDraft> relations) {
        var parsed = SqlAnalyzer.parse(sql);
        assertThat(parsed.statements()).as("test SQL must parse: %s", sql).isNotEmpty();
        return JoinDuplicateCheck.check(parsed.statements(), relations, "ds", "shop");
    }

    private static void assertRejected(String sql) {
        assertRejected(sql, RELATIONS);
    }

    private static void assertRejected(String sql, List<TableRelationDraft> relations) {
        assertThatThrownBy(() -> check(sql, relations)).isInstanceOfSatisfying(ToolExecuteException.class,
            e -> assertThat(e.getToolError()).isEqualTo(ToolError.JOIN_REPEATS_VALUES));
    }

    @Test
    void theRejectionNamesTheAggregateBothTablesTheJoinAndTheFix() {
        assertThatThrownBy(() -> check("SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id"))
            .hasMessageContaining("SUM(o.amount)")
            .hasMessageContaining("shop.orders.id = shop.items.order_id")
            .hasMessageContaining("Pre-aggregate shop.items")
            .hasMessageContaining("CTE");
        assertThatThrownBy(() -> check("SELECT SUM(o.amount) FROM orders o JOIN customers c ON c.id = o.customer_id "
            + "JOIN payments p ON p.customer_id = c.id"))
            .hasMessageContaining("shop.orders").hasMessageContaining("shop.payments");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT AVG(o.amount) FROM orders o LEFT JOIN items i ON o.id = i.order_id",
        "SELECT COUNT(o.id) FROM orders o, items i WHERE i.order_id = o.id",
        "SELECT SUM(amount) OVER () FROM (SELECT o.amount, i.qty FROM orders o JOIN items i ON i.order_id = o.id) t",
        "SELECT i.product_id, SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id GROUP BY i.product_id",
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id JOIN products p ON p.id = i.product_id",
        "SELECT SUM(COALESCE(o.amount, 0)) FROM orders o JOIN items i ON (i.order_id = o.id)",
        "SELECT SUM(CASE WHEN o.status = 'paid' THEN o.amount END) FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT SUM(o.amount + i.qty) FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT o.region FROM orders o JOIN items i ON i.order_id = o.id GROUP BY o.region HAVING SUM(o.amount) > 1",
        "SELECT 1 FROM products p WHERE p.id IN (SELECT MAX(i.product_id) FROM orders o JOIN items i ON i.order_id = o.id HAVING SUM(o.amount) > 1)",
        "SELECT SUM(o.qty) FROM products p JOIN items i ON i.product_id = p.id JOIN orders o ON o.id = i.order_id"
    })
    @DisplayName("a one-side value crossing to the many side is rejected")
    void oneToManyIsRejected(String sql) {
        assertRejected(sql);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT SUM(i.qty) FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT c.region, SUM(i.qty * o.rate) FROM items i JOIN orders o ON i.order_id = o.id JOIN customers c ON c.id = o.customer_id GROUP BY c.region",
        "SELECT SUM(i.qty) FROM items i JOIN orders o ON i.order_id = o.id WHERE o.status = 'paid' AND i.qty > 1",
        "SELECT COUNT(*) FROM items i JOIN orders o ON i.order_id = o.id"
    })
    @DisplayName("many-side values are verified")
    void manySideIsVerified(String sql) {
        assertThat(check(sql)).isEqualTo(JoinCheck.verified);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT SUM(o.amount) FROM orders o JOIN customers c ON c.id = o.customer_id JOIN payments p ON p.customer_id = c.id",
        "SELECT SUM(p.amount) FROM customers c JOIN orders o ON c.id = o.customer_id JOIN payments p ON p.customer_id = c.id",
        "SELECT SUM(o.amount) FROM orders o JOIN customers c ON c.id = o.customer_id JOIN payments p ON p.customer_id = c.id WHERE c.region = 'N' AND o.status = 'paid'",
        "SELECT SUM(o.amount) FROM orders o JOIN payments p ON p.customer_id = o.customer_id"
    })
    @DisplayName("two fact tables joined through a shared dimension are rejected")
    void factsThroughADimensionAreRejected(String sql) {
        assertRejected(sql);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "WITH q AS (SELECT order_id, SUM(qty) AS qty FROM items GROUP BY order_id) "
            + "SELECT SUM(o.amount), SUM(q.qty) FROM orders o JOIN q ON q.order_id = o.id",
        "SELECT SUM(o.amount) FROM orders o JOIN (SELECT DISTINCT order_id FROM items) q ON q.order_id = o.id",
        "SELECT SUM(o.amount) FROM orders o CROSS JOIN (SELECT MAX(qty) AS top FROM items) q",
        "WITH a AS (SELECT customer_id, SUM(amount) t FROM orders GROUP BY customer_id), "
            + "b AS (SELECT customer_id AS cid, SUM(amount) t FROM payments GROUP BY 1) "
            + "SELECT SUM(a.t), SUM(b.t) FROM a JOIN b ON a.customer_id = b.cid"
    })
    @DisplayName("aggregating to the join key first is safe")
    void preAggregatedIsAllowed(String sql) {
        assertThat(check(sql)).isEqualTo(JoinCheck.verified);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "WITH q AS (SELECT order_id, qty FROM items) SELECT SUM(o.amount) FROM orders o JOIN q ON q.order_id = o.id",
        "WITH q AS (SELECT * FROM items), r AS (SELECT * FROM q) SELECT SUM(o.amount) FROM orders o JOIN r ON r.order_id = o.id",
        "WITH j AS (SELECT o.amount AS value, i.qty FROM orders o JOIN items i ON i.order_id = o.id) SELECT SUM(j.value) FROM j",
        "SELECT SUM(t.amount) FROM (SELECT x.amount, i.qty FROM (SELECT * FROM orders) x JOIN items i ON i.order_id = x.id) t",
        "WITH q(oid, n) AS (SELECT order_id, qty FROM items) SELECT SUM(o.amount) FROM orders o JOIN q ON q.oid = o.id",
        "WITH a AS (SELECT customer_id, SUM(amount) t FROM orders GROUP BY customer_id) "
            + "SELECT SUM(a.t) FROM a JOIN payments p ON p.customer_id = a.customer_id"
    })
    @DisplayName("a CTE or subquery that keeps the row grain does not hide the repetition")
    void plainCteIsRejected(String sql) {
        assertRejected(sql);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT COUNT(DISTINCT o.id), MAX(o.amount), MIN(o.amount) FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT SUM(DISTINCT o.amount) FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT o.amount, i.qty FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT SUM(o.amount) FROM orders o",
        "SELECT SUM(o.amount) FROM orders o WHERE EXISTS (SELECT 1 FROM items i WHERE i.order_id = o.id)",
        "SELECT SUM(o.amount) FROM orders o WHERE o.id IN (SELECT i.order_id FROM items i)"
    })
    @DisplayName("DISTINCT, MIN, MAX, EXISTS, IN and single tables need no check")
    void nothingToCheck(String sql) {
        assertThat(check(sql)).isEqualTo(JoinCheck.not_needed);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // No confirmed relation, or not on the confirmed columns.
        "SELECT SUM(o.amount) FROM orders o JOIN shipments s ON s.order_id = o.id",
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.parent_id = o.id",
        "SELECT SUM(o.amount) FROM orders o JOIN archive.items i ON i.order_id = o.id",
        "SELECT SUM(o.amount) FROM orders o CROSS JOIN items i",
        "SELECT SUM(o.amount) FROM orders o NATURAL JOIN items i",
        // An unqualified column has no provable owner.
        "SELECT SUM(amount) FROM orders o JOIN items i ON i.order_id = o.id",
        // The many side may have been reduced to one row.
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id AND i.line_no = 1",
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id WHERE i.line_no = 1",
        "SELECT SUM(CASE WHEN i.line_no = 1 THEN o.amount ELSE 0 END) FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id AND i.line_no = o.main_line",
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id JOIN products p ON p.id = i.product_id WHERE p.kind = 'main'",
        "SELECT SUM(o.amount) FROM orders o JOIN (SELECT order_id, ROW_NUMBER() OVER (PARTITION BY order_id ORDER BY id) rn FROM items) i ON i.order_id = o.id WHERE i.rn = 1",
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id WHERE NOT EXISTS (SELECT 1 FROM items x WHERE x.order_id = i.order_id AND x.id > i.id)",
        // An unqualified name in a subquery may belong to the many side outside it.
        "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id WHERE o.main_line IN (SELECT line_no FROM shipments s)",
        // Grouped finer than the join key.
        "SELECT SUM(o.amount) FROM orders o JOIN (SELECT order_id, product_id, SUM(qty) q FROM items GROUP BY order_id, product_id) q ON q.order_id = o.id",
        "SELECT SUM(o.amount) FROM orders o JOIN (SELECT order_id FROM items UNION ALL SELECT order_id FROM items) q ON q.order_id = o.id",
        // Semi joins add no rows, a count can keep single matches only, and a division can spread the value.
        "SELECT SUM(o.amount) FROM orders o LEFT SEMI JOIN items i ON i.order_id = o.id",
        "SELECT o.id, SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id GROUP BY o.id HAVING COUNT(*) = 1",
        "SELECT o.id, SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id GROUP BY o.id HAVING COUNT(o.id) = 1",
        "WITH n AS (SELECT order_id, COUNT(*) AS lines FROM items GROUP BY order_id) SELECT SUM(o.amount / n.lines) FROM orders o JOIN items i ON i.order_id = o.id JOIN n ON n.order_id = o.id",
        "SELECT SUM(o.amount / i.line_count) FROM orders o JOIN items i ON i.order_id = o.id",
        // Counting joined rows is not proof of an error, and not proof of a correct figure either.
        "SELECT COUNT(*) FROM orders o JOIN customers c ON c.id = o.customer_id JOIN payments p ON p.customer_id = c.id",
        "SELECT SUM(CASE WHEN o.status = 'paid' THEN 1 ELSE 0 END) FROM orders o JOIN items i ON i.order_id = o.id",
        "SELECT SUM(COALESCE(i.price, o.amount)) FROM orders o JOIN items i ON i.order_id = o.id"
    })
    @DisplayName("anything short of proof runs and is reported as unverified")
    void unprovenIsUnverified(String sql) {
        assertThat(check(sql)).isEqualTo(JoinCheck.unverified);
    }

    @Test
    void withoutRelationsAJoinIsUnverified() {
        assertThat(check("SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id", List.of()))
            .isEqualTo(JoinCheck.unverified);
    }

    @Test
    @DisplayName("the direction comes from the declared cardinality, not from the fact and dimension columns")
    void reversedRelationDirection() {
        var reversed = List.of(relation("orders", "id", "items", "order_id", "ONE_TO_MANY"));
        assertRejected("SELECT SUM(o.amount) FROM items i JOIN orders o ON i.order_id = o.id", reversed);
        assertThat(check("SELECT SUM(i.qty) FROM items i JOIN orders o ON i.order_id = o.id", reversed))
            .isEqualTo(JoinCheck.verified);
    }

    @Test
    void cardinalityIsReadLikeTheMetricPlanner() {
        String forward = "SELECT SUM(a.v) FROM a JOIN b ON a.k = b.k";
        String backward = "SELECT SUM(b.v) FROM a JOIN b ON a.k = b.k";
        var oneToOne = List.of(relation("a", "k", "b", "k", "ONE_TO_ONE"));
        assertThat(check(forward, oneToOne)).isEqualTo(JoinCheck.verified);
        assertThat(check(backward, oneToOne)).isEqualTo(JoinCheck.verified);
        var manyToMany = List.of(relation("a", "k", "b", "k", "MANY_TO_MANY"));
        assertRejected(forward, manyToMany);
        assertRejected(backward, manyToMany);
        var undeclared = List.of(new TableRelationDraft("subject", "a", "ds", "shop", "a", "k", "b", "ds", "shop", "b",
            "k", null, null, 1, "relation", false, false));
        assertThat(check(forward, undeclared)).isEqualTo(JoinCheck.unverified);
        var otherSource = List.of(new TableRelationDraft("subject", "a", "other", "shop", "a", "k", "b", "other",
            "shop", "b", "k", "ONE_TO_MANY", null, 1));
        assertThat(check(forward, otherSource)).isEqualTo(JoinCheck.unverified);
        var conflicting = List.of(oneToOne.getFirst(), manyToMany.getFirst());
        assertThat(check(forward, conflicting)).isEqualTo(JoinCheck.unverified);
    }

    @Test
    void aliasesSchemasQuotesAndCaseResolveToTheSameTables() {
        assertRejected("SELECT SUM(\"O\".Amount) FROM SHOP.Orders O JOIN shop.\"ITEMS\" AS I ON I.Order_Id = o.ID");
        assertRejected("SELECT SUM(orders.amount) FROM shop.orders JOIN items ON items.order_id = orders.id");
        assertRejected("SELECT SUM(shop.orders.amount) FROM shop.orders JOIN shop.items ON shop.items.order_id = shop.orders.id");
    }

    @Test
    @DisplayName("a filter on the join key itself does not make the many side unique")
    void joinKeyFilterKeepsTheProof() {
        assertRejected("SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id WHERE i.order_id = 7");
        assertRejected("SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id "
            + "WHERE o.customer_id IN (SELECT c.id FROM customers c)");
    }

    @Test
    void oneUncertainStatementMakesTheWholeResultUnverified() {
        assertThat(check("SELECT SUM(i.qty) FROM items i JOIN orders o ON i.order_id = o.id UNION ALL "
            + "SELECT SUM(o.amount) FROM orders o JOIN shipments s ON s.order_id = o.id")).isEqualTo(JoinCheck.unverified);
    }
}
