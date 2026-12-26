
    /** Internal lookup only. Supply IDs from the authorized parent result. */
    public java.util.Map<String, java.util.List<{{view}}>> loadByParentIds(java.util.Set<String> ids) {
        var keys = java.util.List.copyOf(ids);
        var result = new java.util.LinkedHashMap<String, java.util.List<{{view}}>>();
        for (int start = 0; start < keys.size(); start += 500) {
            var batch = keys.subList(start, Math.min(start + 500, keys.size()));
            var requested = java.util.Set.copyOf(batch);
            for (var row : dao.findByParentIds(batch)) {
                String owner = row.get{{ForeignKey}}();
                if (owner != null && requested.contains(owner)) {
                    result.computeIfAbsent(owner, ignored -> new java.util.ArrayList<>()).add(toView(row));
                }
            }
        }
        result.replaceAll((key, items) -> java.util.List.copyOf(items));
        return result;
    }
