package {{consumer}}.service.rest.bean.internal.{{module}};

import io.github.meteefilm.gebira.web.BaseReq;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

{{querySchema}}@Getter
@Setter
public class {{entity}}ListReq extends BaseReq {
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private Filter data;

    @Schema(name = "{{entity}}ListFilter"{{filterSchema}})
    public record Filter({{fields}}) {}
}
