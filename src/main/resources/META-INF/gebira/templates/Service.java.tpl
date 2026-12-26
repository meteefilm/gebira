package {{servicePackage}};

import {{consumer}}.backend.hb.dao.{{module}}.{{entity}}DAO;
import {{entityType}};
import io.github.meteefilm.gebira.service.BaseService;
import io.github.meteefilm.gebira.web.RestBadRequestException;
import {{consumer}}.service.rest.bean.internal.{{module}}.*;
import java.util.Date;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Transactional(readOnly = true)
public abstract class Generated{{entity}}Service extends BaseService<{{entity}}, String, {{entity}}DAO> {

{{daoInjection}}

{{methods}}
}
