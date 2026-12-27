package {{consumer}}.backend.hb.dao.{{module}};

import io.gebira.dao.BaseDAO;
import {{entityType}};
import org.springframework.stereotype.Repository;

{{daoDeclaration}} {{daoName}} extends BaseDAO<{{entity}}, String> {
    public {{daoName}}() {
        super({{entity}}.class);
    }
{{listDao}}}
