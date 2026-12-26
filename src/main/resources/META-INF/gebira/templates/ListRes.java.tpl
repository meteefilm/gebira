package {{consumer}}.service.rest.bean.internal.{{module}};

import io.github.meteefilm.gebira.web.BaseRes;
import java.util.List;
import lombok.Getter;

@Getter
public class {{entity}}ListRes extends BaseRes {
    private final List<{{view}}> dataList;

    public {{entity}}ListRes(List<{{view}}> rows) {
        dataList = rows;
        setTotalCount(rows.size());
        setErrorcode(0);
    }
}
