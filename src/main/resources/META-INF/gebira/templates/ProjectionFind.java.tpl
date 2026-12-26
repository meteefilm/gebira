    @GebiApi(module = "{{module}}", name = "{{route}}_find", summary = "Find by ID")
    public FindRes<{{view}}> find({{prefix}}FindReq request) {
        io.github.meteefilm.gebira.security.AuthContext.requireAccess("{{route}}_find");
        if (request == null || request.data() == null) throw new RestBadRequestException();
        var f = request.data();
        if ({{missingFindKey}}) throw new RestBadRequestException();
{{beforeFind}}{{resolveFind}}
    }
