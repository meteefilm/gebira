package {{daoPackage}};

import {{entityType}};
import io.github.meteefilm.gebira.dao.BaseDAO;
import org.springframework.stereotype.Repository;

@Repository
public class {{daoName}} extends BaseDAO<{{entity}}, {{idType}}> {
    private static final boolean GEBI_GENERATED_PROJECTION_DAO = true;

    public {{daoName}}() { super({{entity}}.class); }
}