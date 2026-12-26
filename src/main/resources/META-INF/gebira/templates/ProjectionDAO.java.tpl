package {{daoPackage}};

import {{entityType}};
import io.github.meteefilm.gebira.dao.BaseDAO;
import java.util.List;

{{daoDeclaration}} {{daoName}} extends BaseDAO<{{entity}}, {{idType}}> {
    private static final boolean GEBI_GENERATED_PROJECTION_DAO = true;

    {{constructorAccess}} {{daoName}}() { super({{entity}}.class); }

{{querySchema}}    public record {{prefix}}Query(
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED)
            {{prefix}}Filter data) {}
{{filterSchema}}    public record {{prefix}}Filter({{filters}}) {}

    public List<{{entity}}> search({{prefix}}Filter f, boolean one) {
        return query("SELECT x.* FROM {{table}} x")
{{conditions}}                .list();
    }
}
