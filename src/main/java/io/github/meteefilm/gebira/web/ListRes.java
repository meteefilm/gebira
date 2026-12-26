package io.github.meteefilm.gebira.web;

import java.util.List;
import lombok.Getter;

@Getter
public class ListRes<T> extends BaseRes {
    private final List<T> dataList;

    public ListRes(List<T> rows) { this(rows, rows.size()); }

    public ListRes(List<T> rows, int totalCount) {
        dataList = rows;
        setTotalCount(totalCount);
        setErrorcode(0);
    }

    public FindRes<T> first() {
        return new FindRes<>(dataList.isEmpty() ? null : dataList.getFirst(), getTotalCount());
    }
}
