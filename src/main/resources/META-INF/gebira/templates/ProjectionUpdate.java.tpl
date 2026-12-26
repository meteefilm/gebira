    protected void validateInput({{prefix}}Mode mode, {{prefix}}Data data) {}
    protected void validateMapping({{prefix}}Data data) {}
    protected void beforeInsert({{entity}} row, {{prefix}}Data data) {}
    protected void afterMapping({{entity}} row, {{prefix}}Data data) {}
{{hooks}}
    private {{idType}} key({{prefix}}Data d) {
        if ({{invalidKey}}) throw new RestBadRequestException();
        return {{key}};
    }

    protected {{idType}} insertId({{prefix}}Data d) { return {{defaultId}}; }

    private void mapFields({{entity}} row, {{prefix}}Data d) {
        validateMapping(d);
{{assignments}}        afterMapping(row, d);
    }

    private {{resultType}} resultKey({{entity}} row) {
        return {{resultKey}};
    }

    private {{prefix}}Saved success({{resultDataType}} data) {
        return new {{prefix}}Saved(0, null, data);
    }

    protected final {{entity}} createRow({{prefix}}Data d, String actor,
            java.util.function.Consumer<{{entity}}> customize) {
        return createRow(d, actor, customize, insertId(d));
    }

    protected final {{entity}} createRow({{prefix}}Data d, String actor,
            java.util.function.Consumer<{{entity}}> customize, {{idType}} insertId) {
        var row = new {{entity}}();
{{insertKey}}        mapFields(row, d);
        beforeInsert(row, d);
        customize.accept(row);
{{insertAudit}}        insert(row);
        return row;
    }

    @Transactional
    @GebiApi(module = "{{module}}", name = "{{route}}_update", summary = "Write by mode")
    public {{prefix}}Saved save({{prefix}}Change request) {
        if (request == null || request.mode() == null || request.data() == null) throw new RestBadRequestException();
        var mode = request.mode();
        String actor = io.github.meteefilm.gebira.security.AuthContext.requireAccess("{{route}}_update:" + mode.name());
{{beanDispatch}}{{requiredChecks}}{{constraints}}        validateInput(mode, d);
{{beforeData}}        switch (mode) {
{{direct}}            default -> { }
        }
{{existingDispatch}}    }
