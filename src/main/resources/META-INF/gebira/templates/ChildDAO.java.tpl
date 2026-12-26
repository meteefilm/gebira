
    public java.util.List<{{entity}}> findByParentIds(java.util.List<String> ids) {
        if (ids.isEmpty()) return java.util.List.of();
        return query("SELECT t.* FROM {{table}} t WHERE t.{{foreignColumn}} IN (:ids)"
                + " ORDER BY t.{{foreignColumn}}, t.{{idColumn}}")
                .param("ids", ids).list();
    }
