    public Optional<{{view}}> findById(String code) {
        return findEntityById(code)
                .map({{findMapper}})
                .map(view -> java.util.Objects.requireNonNull(afterFind(view), "afterFind returned null"));
    }

    /** Once on a successful lookup, after afterRead. */
    protected {{view}} afterFind({{view}} view) {
        return view;
    }

    @io.github.meteefilm.gebira.annotation.GebiApi(module = "{{module}}", name = "{{route}}_find", summary = "Find by ID")
    public {{entity}}Res find({{entity}}Req request) {
        io.github.meteefilm.gebira.security.AuthContext.requireAccess("{{route}}_find");
        if (request == null || request.getData() == null) {
            throw new RestBadRequestException();
        }
        String code = request.getData().get{{Key}}();
        if (code == null || code.isBlank(){{keyValidation}}) {
            throw new RestBadRequestException();
        }
{{beforeFind}}        var response = new {{entity}}Res();
        var result = findById(code);
        response.setData(result.orElse(null));
        response.setTotalCount(result.isPresent() ? 1 : 0);
        response.setErrorcode(result.isPresent() ? 0 : 1);
        if (result.isEmpty()) {
            response.setErrormessage("ไม่พบข้อมูล");
        }
        return {{openFind}}response{{closeFind}};
    }
