package {{consumer}}.service.rest.bean.internal.{{module}};

import io.github.meteefilm.gebira.web.BaseRes;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class {{entity}}Res extends BaseRes {
    private {{view}} data;
}
