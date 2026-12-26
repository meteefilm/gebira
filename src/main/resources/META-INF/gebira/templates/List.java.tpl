
    @io.github.meteefilm.gebira.annotation.GebiApi(module = "{{module}}", name = "{{route}}_list", summary = "List results")
    public {{entity}}ListRes list({{entity}}ListReq request) {
        io.github.meteefilm.gebira.security.AuthContext.requireAccess("{{route}}_list");
        if (request == null || request.getData() == null) {
            throw new RestBadRequestException();
        }
{{beforeList}}        var rows = {{listMapper}};
        return {{openList}}new {{entity}}ListRes(afterList(rows)){{closeList}};
    }

    /** Once per list, including empty results. Return a new list to change rows. */
    protected java.util.List<{{view}}> afterList(java.util.List<{{view}}> rows) {
        return rows;
    }
