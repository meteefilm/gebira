package io.github.meteefilm.gebira.dao;

import io.github.meteefilm.gebira.web.RestBadRequestException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Parameter;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.Table;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class BaseDAO<T, ID extends Serializable> {

    @PersistenceContext
    protected EntityManager em;

    private final Class<T> entityClass;

    public BaseDAO(Class<T> entityClass) {
        this.entityClass = entityClass;
    }

    /** Oracle MAX+1. Use fixed column names and insert in the same write transaction. */
    protected NextKeyBuilder nextKey(String column) {
        return new NextKeyBuilder(column);
    }

    public final class NextKeyBuilder {
        private final String table;
        private final SqlQuery candidate;
        private int width;

        private NextKeyBuilder(String column) {
            Table mapping = entityClass.getAnnotation(Table.class);
            if (mapping == null || !mapping.catalog().isEmpty()) {
                throw new IllegalArgumentException("Expected an explicit Oracle @Table mapping");
            }
            table = (mapping.schema().isEmpty() ? "" : name(mapping.schema()) + ".") + name(mapping.name());
            candidate = query("SELECT NVL(MAX(TO_NUMBER(" + name(column) + ")), 0) + 1 FROM " + table);
        }

        private static String name(String value) {
            if (value == null || !value.matches("[A-Za-z][A-Za-z0-9_]*")) {
                throw new IllegalArgumentException("Expected an unquoted SQL identifier");
            }
            return value;
        }

        public NextKeyBuilder eq(String column, Object value) {
            candidate.eq(name(column), value);
            return this;
        }

        public NextKeyBuilder length(int digits) {
            if (digits < 1 || digits > 38) throw new IllegalArgumentException("Expected 1 to 38 digits");
            width = digits;
            return this;
        }

        public String get() {
            if (TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !em.isJoinedToTransaction()) {
                throw new IllegalStateException("nextKey requires a write transaction");
            }
            // Serialize writers even when the selected group has no rows yet.
            em.createNativeQuery("LOCK TABLE " + table + " IN EXCLUSIVE MODE").executeUpdate();
            em.flush();
            var next = sqlNumber(candidate.singleValue()).toBigIntegerExact();
            String digits = next.toString();
            if (next.signum() <= 0 || digits.length() > (width == 0 ? 38 : width)) {
                throw new IllegalStateException("Next key is outside the requested range");
            }
            return width == 0 ? digits : "0".repeat(width - digits.length()) + digits;
        }
    }

    /** Start a fresh SELECT with a fixed FROM/JOIN clause. Keep SQL and column names in DAO code. */
    protected SqlQuery query(String select) {
        return new SqlQuery(select);
    }

    protected final class SqlQuery {
        private final String select;
        private final List<String> filters = new ArrayList<>();
        private final Map<String, Object> params = new LinkedHashMap<>();
        private String order = "";

        private SqlQuery(String select) {
            this.select = select.strip();
        }

        /** Bind a named value anywhere in fixed SQL, including nested SELECTs. */
        public SqlQuery param(String name, Object value) {
            if (name == null || !name.matches("[A-Za-z][A-Za-z0-9_]*")) {
                throw new IllegalArgumentException("Expected a parameter name without ':'");
            }
            if (params.containsKey(name)) {
                throw new IllegalArgumentException("Duplicate parameter: " + name);
            }
            params.put(name, value);
            return this;
        }

        public SqlQuery eq(String column, Object value) {
            if (missing(value)) {
                throw new IllegalArgumentException("Missing required value for " + column);
            }
            return condition(column, "=", value);
        }

        public SqlQuery eqIfPresent(String column, Object value) {
            return missing(value) ? this : eq(column, value);
        }

        public SqlQuery containsIfPresent(String column, String text) {
            return missing(text) ? this : condition(column, "LIKE", "%" + text + "%");
        }

        public SqlQuery containsIgnoreCaseIfPresent(String column, String text) {
            if (!missing(text)) {
                String key = "like_" + params.size();
                filters.add("UPPER(" + identifier(column) + ") LIKE UPPER(:" + key + ")");
                param(key, "%" + text + "%");
            }
            return this;
        }

        public SqlQuery fromIfPresent(String column, java.sql.Timestamp value) {
            return value == null ? this : condition(column, ">=", value);
        }

        public SqlQuery untilIfPresent(String column, java.sql.Timestamp value) {
            return value == null ? this : condition(column, "<=", value);
        }

        public SqlQuery gtIfPresent(String column, Object value) {
            return value == null ? this : condition(column, ">", value);
        }

        public SqlQuery geIfPresent(String column, Object value) {
            return value == null ? this : condition(column, ">=", value);
        }

        public SqlQuery ltIfPresent(String column, Object value) {
            return value == null ? this : condition(column, "<", value);
        }

        public SqlQuery leIfPresent(String column, Object value) {
            return value == null ? this : condition(column, "<=", value);
        }

        public <V extends Comparable<? super V>> SqlQuery betweenIfPresent(String column, V from, V to) {
            if (from != null && to != null && from.compareTo(to) > 0) {
                throw new RestBadRequestException("Range from exceeds to for " + identifier(column));
            }
            return geIfPresent(column, from).leIfPresent(column, to);
        }

        public SqlQuery inIfPresent(String column, List<?> values) {
            if (values == null) return this;
            String name = identifier(column);
            if (values.isEmpty()) {
                filters.add("1 = 0");
                return this;
            }
            if (values.stream().anyMatch(this::missing)) {
                throw new RestBadRequestException("IN values must not be null or blank for " + column);
            }
            // Oracle limits each IN expression to 1000 values on supported legacy versions.
            var alternatives = new java.util.StringJoiner(" OR ", "(", ")");
            for (int start = 0; start < values.size(); start += 1000) {
                var placeholders = new java.util.StringJoiner(", ", name + " IN (", ")");
                for (Object value : values.subList(start, Math.min(start + 1000, values.size()))) {
                    String key = "in_" + params.size();
                    param(key, value);
                    placeholders.add(":" + key);
                }
                alternatives.add(placeholders.toString());
            }
            filters.add(alternatives.toString());
            return this;
        }

        public SqlQuery isNullIfPresent(String column, Boolean value) {
            if (value != null) {
                filters.add(identifier(column) + (value ? " IS NULL" : " IS NOT NULL"));
            }
            return this;
        }

        private String whereClause() {
            return filters.isEmpty() ? "" : " WHERE " + String.join(" AND ", filters);
        }

        private Object singleValue() {
            Query q = em.createNativeQuery(select + whereClause());
            return bindParams(q, params, true).getSingleResult();
        }

        public int count() {
            String where = whereClause();
            Query q = em.createNativeQuery("SELECT COUNT(*) FROM (" + select + where + ") counted");
            bindParams(q, params, true);
            return ((Number) q.getSingleResult()).intValue();
        }

        private boolean missing(Object value) {
            return value == null || value instanceof String text && text.isBlank();
        }

        private String identifier(String column) {
            if (!column.matches("[A-Za-z][A-Za-z0-9_]*([.][A-Za-z][A-Za-z0-9_]*)?")) {
                throw new IllegalArgumentException("Expected a column or alias.column");
            }
            return column;
        }

        private SqlQuery condition(String column, String operator, Object value) {
            String name = identifier(column).replace('.', '_') + "_" + params.size();
            param(name, value);
            filters.add(column + " " + operator + " :" + name);
            return this;
        }

        /** Match whole tuples, so (1,2) and (3,4) never admit (1,4). */
        public SqlQuery keys(List<BatchKey> keys, String... columns) {
            if (columns.length == 0) throw new IllegalArgumentException("Expected key columns");
            if (keys.isEmpty()) {
                filters.add("1 = 0");
                return this;
            }
            var alternatives = new java.util.StringJoiner(" OR ", "(", ")");
            for (var key : keys) {
                if (key.parts().size() != columns.length) throw new IllegalArgumentException("Key arity mismatch");
                var tuple = new java.util.StringJoiner(" AND ", "(", ")");
                for (int i = 0; i < columns.length; i++) {
                    String name = "key_" + params.size();
                    tuple.add(identifier(columns[i]) + " = :" + name);
                    param(name, key.parts().get(i));
                }
                alternatives.add(tuple.toString());
            }
            filters.add(alternatives.toString());
            return this;
        }

        public SqlQuery orderBy(String column) {
            order = " ORDER BY " + identifier(column);
            return this;
        }

        public List<T> list() {
            return list(entityClass);
        }

        public <R> List<R> list(Class<R> resultClass) {
            return page(resultClass, 0, null);
        }

        @SuppressWarnings("unchecked")
        public <R> List<R> page(Class<R> resultClass, int offset, Integer limit) {
            String where = whereClause();
            Query query = em.createNativeQuery(select + where + order, resultClass.isRecord() ? Object[].class : resultClass);
            bindParams(query, params, true);
            if (limit != null) {
                query.setFirstResult(offset);
                query.setMaxResults(limit);
            }
            if (resultClass.isRecord()) {
                return RecordRowMapper.map(resultClass, query.getResultList());
            }
            return query.getResultList();
        }
    }

    public List<T> findAll() {
        var cb = em.getCriteriaBuilder();
        var cq = cb.createQuery(entityClass);
        var root = cq.from(entityClass);
        cq.select(root);
        TypedQuery<T> q = em.createQuery(cq);
        return q.getResultList();
    }

    public T findById(ID id) {
        return em.find(entityClass, id);
    }

    public List<T> findRange(int beginRow, int endRow) {
        var cq = em.getCriteriaBuilder().createQuery(entityClass);
        cq.select(cq.from(entityClass));
        var q = em.createQuery(cq);
        q.setFirstResult(Math.max(0, beginRow - 1));
        q.setMaxResults(endRow - beginRow + 1);
        return q.getResultList();
    }

    public List<T> findOne() {
        return findRange(1, 1);
    }

    public List<T> findTop(int beginRow, int numRow) {
        var cq = em.getCriteriaBuilder().createQuery(entityClass);
        cq.select(cq.from(entityClass));
        var q = em.createQuery(cq);
        q.setFirstResult(Math.max(0, beginRow - 1));
        q.setMaxResults(numRow);
        return q.getResultList();
    }

    public List<T> findBySQL(String sql) {
        return em.createNativeQuery(sql, entityClass).getResultList();
    }

    public T findSingleBySQL(String sql) {
        var list = em.createNativeQuery(sql, entityClass).getResultList();
        return list.isEmpty() ? null : entityClass.cast(list.get(0));
    }

    public boolean findCheckBySQL(String sql) {
        var list = em.createNativeQuery(sql, entityClass).getResultList();
        return !list.isEmpty();
    }

    public int executeBySQL(String sql) {
        return em.createNativeQuery(sql).executeUpdate();
    }

    public void delete(T entity) {
        T managed = em.contains(entity) ? entity : em.merge(entity);
        em.remove(managed);
    }

    public void persist(T entity) {
        em.persist(entity);
    }

    public Serializable save(T entity) {
        em.persist(entity);
        em.flush();
        return null;
    }

    public void update(T entity) {
        em.merge(entity);
    }

    public T merge(T entity) {
        return em.merge(entity);
    }

    public void saveOrUpdate(T entity) {
        if (em.contains(entity)) {
            em.merge(entity);
        } else {
            em.persist(entity);
        }
    }

    // ---------------------------------------------------------------------------------
    // Parameterized native query (ป้องกัน SQL Injection) — ค่าจากผู้ใช้ต้องส่งเป็น named parameter
    // (:name) ผ่าน params เสมอ ห้ามต่อ string เข้าไปใน SQL (แนวเดียวกับที่แก้ใน DTPService)
    // ---------------------------------------------------------------------------------

    /**
     * ผูกค่าให้ named parameter ที่ query นี้ประกาศไว้เท่านั้น (method เดียวอาจสร้างหลาย query
     * จาก params ชุดเดียวกัน) แล้วคืน query เดิมเพื่อเรียกต่อได้
     */
    protected Query bindParams(Query q, Map<String, ?> params) {
        return bindParams(q, params, false);
    }

    private Query bindParams(Query q, Map<String, ?> params, boolean strict) {
        if (!strict && (params == null || params.isEmpty())) {
            return q;
        }
        Set<String> declared = new HashSet<>();
        for (Parameter<?> p : q.getParameters()) {
            if (p.getName() != null) {
                declared.add(p.getName());
            } else if (strict) {
                throw new IllegalArgumentException("Use named parameters in SqlQuery");
            }
        }
        if (strict && !declared.equals(params.keySet())) {
            throw new IllegalArgumentException("SQL parameter names do not match the supplied bindings");
        }
        for (Map.Entry<String, ?> e : params.entrySet()) {
            if (declared.contains(e.getKey())) {
                q.setParameter(e.getKey(), e.getValue());
            }
        }
        return q;
    }

    /**
     * ค่าที่เดิมต่อเข้า SQL เป็นตัวเลขแบบไม่มี quote (เช่น CUSTOMER_ID = 123) แต่ field เป็น String:
     * bind เป็นตัวเลขเพื่อให้ Oracle เทียบแบบตัวเลขเหมือนเดิม ค่าที่ไม่ใช่ตัวเลขจะ error เหมือน SQL เดิม
     */
    protected static java.math.BigDecimal sqlNumber(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.math.BigDecimal bd) {
            return bd;
        }
        return new java.math.BigDecimal(value.toString().trim());
    }

    // Keep all values as named parameters for bindParams.
    protected static String sqlText(CharSequence sql, Map<String, ?> params) {
        return sql.toString();
    }

    public T findSingleBySQL(String sql, Map<String, ?> params) {
        var list = bindParams(em.createNativeQuery(sqlText(sql, params), entityClass), params).getResultList();
        return list.isEmpty() ? null : entityClass.cast(list.get(0));
    }

    public boolean findCheckBySQL(String sql, Map<String, ?> params) {
        return !bindParams(em.createNativeQuery(sqlText(sql, params), entityClass), params).getResultList().isEmpty();
    }

    @SuppressWarnings("unchecked")
    public <R> List<R> listBySQL(String sql, Class<R> resultClass, Map<String, Object> params) {
        Query q = em.createNativeQuery(sqlText(sql, params), resultClass);
        bindParams(q, params);
        return q.getResultList();
    }

    public <R> R singleBySQL(String sql, Class<R> resultClass, Map<String, Object> params) {
        List<R> list = listBySQL(sql, resultClass, params);
        return list.isEmpty() ? null : list.get(0);
    }

    public List<T> findBySQL(String sql, Map<String, Object> params) {
        return listBySQL(sql, entityClass, params);
    }

    public int executeBySQL(String sql, Map<String, Object> params) {
        Query q = em.createNativeQuery(sqlText(sql, params));
        bindParams(q, params);
        return q.executeUpdate();
    }

    /** ผลลัพธ์คอลัมน์เดียว แถวแรก (null ถ้าไม่มีแถว) */
    public Object scalarBySQL(String sql, Map<String, Object> params) {
        Query q = em.createNativeQuery(sqlText(sql, params));
        bindParams(q, params);
        List<?> list = q.getResultList();
        return list.isEmpty() ? null : list.get(0);
    }
}
