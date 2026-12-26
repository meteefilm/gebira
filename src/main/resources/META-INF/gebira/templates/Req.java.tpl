package {{consumer}}.service.rest.bean.internal.{{module}};

import io.github.meteefilm.gebira.web.BaseReq;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class {{entity}}Req extends BaseReq {
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private {{entity}}Data data;

    @Data
    public static class {{entity}}Data {
        @Schema({{keySchemaPattern}}requiredMode = Schema.RequiredMode.REQUIRED)
        private String {{key}};
    }

}
