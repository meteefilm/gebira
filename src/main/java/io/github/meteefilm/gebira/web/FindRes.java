package io.github.meteefilm.gebira.web;

import lombok.Getter;

@Getter
public final class FindRes<T> extends BaseRes {
    private final T data;

    public FindRes(T data, int totalCount) {
        this.data = data;
        setTotalCount(totalCount);
        setErrorcode(data == null ? 1 : 0);
        if (data == null) setErrormessage("ไม่พบข้อมูล");
    }
}
