
    public java.util.List<{{entity}}> findMatching(
            {{consumer}}.service.rest.bean.internal.{{module}}.{{entity}}ListReq.Filter filter) {
        return query("SELECT t.* FROM {{table}} t")
{{predicates}}                .list();
    }
