{{queryRows}}

    private ListRes<{{view}}> readRows({{prefix}}Query request, boolean one) {
        if (request == null || request.data() == null) throw new RestBadRequestException();
        var result = queryRows(request, one);
{{fileMapping}}        return result;
    }
