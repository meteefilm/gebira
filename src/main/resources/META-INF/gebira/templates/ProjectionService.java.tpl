package {{servicePackage}};

import {{entityType}};
import {{daoType}};
{{queryImport}}import io.github.meteefilm.gebira.web.FindRes;
import io.github.meteefilm.gebira.web.ListRes;
import {{dtoPackage}}.{{prefix}}Crud.*;
import io.github.meteefilm.gebira.annotation.GebiApi;
import io.github.meteefilm.gebira.service.BaseService;
import io.github.meteefilm.gebira.web.RestBadRequestException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Transactional(readOnly = true)
public abstract class Generated{{entity}}Service extends BaseService<{{entity}}, {{idType}}, {{dao}}> {
{{fileInjection}}{{daoInjection}}

    protected static java.sql.Timestamp timestamp(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            var format = java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
                    .withResolverStyle(java.time.format.ResolverStyle.STRICT);
            return java.sql.Timestamp.valueOf(java.time.LocalDateTime.parse(text, format));
        } catch (java.time.format.DateTimeParseException ignored) {
            throw new RestBadRequestException("Expected yyyy-MM-dd HH:mm:ss");
        }
    }

{{reads}}{{writes}}
}
