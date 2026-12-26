package {{dtoPackage}};

import io.swagger.v3.oas.annotations.media.Schema;

public final class {{prefix}}Crud {
    private {{prefix}}Crud() {}

{{findDto}}
{{writeDto}}
}
