    @org.springframework.beans.factory.annotation.Autowired
    private {{childService}} childService;

    private java.util.List<{{view}}> toViews(java.util.List<{{entity}}> parents) {
        if (parents.isEmpty()) return java.util.List.of();
        var ids = new java.util.LinkedHashSet<String>();
        for (var parent : parents) ids.add(java.util.Objects.requireNonNull(parent.get{{Key}}()));
        var grouped = childService.loadByParentIds(ids);
        return parents.stream().map(row -> toView(row,
                grouped.getOrDefault(row.get{{Key}}(), java.util.List.of()))).toList();
    }
