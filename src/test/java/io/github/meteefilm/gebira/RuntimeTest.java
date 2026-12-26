package io.github.meteefilm.gebira;

import io.github.meteefilm.gebira.dao.BatchKey;
import io.github.meteefilm.gebira.service.ChildBatch;
import io.github.meteefilm.gebira.security.AuthContext;
import io.github.meteefilm.gebira.web.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.springframework.web.context.request.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeTest {
    @Test void accessIsRequestAndOperationScoped() {
        var request = new MockHttpServletRequest();
        request.setAttribute("user", "spoofed");
        var previous = RequestContextHolder.getRequestAttributes();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            assertThrows(ResponseStatusException.class, () -> AuthContext.requireAccess("book_list"));
            AuthContext.bind(request, "reader", (actor, op) -> "book_list".equals(op));
            assertEquals("reader", AuthContext.requireAccess("book_list"));
            assertEquals(403, assertThrows(ResponseStatusException.class,
                    () -> AuthContext.requireAccess("book_update:R")).getStatusCode().value());
        } finally {
            RequestContextHolder.setRequestAttributes(previous);
        }
    }

    @Test void childrenAreBoundToRequestedCompositeKeysOnly() {
        var parents = Arrays.asList("a", "a", null, "b");
        var assigned = new ArrayList<List<BatchKey>>();
        var results = ChildBatch.attach(parents, id -> BatchKey.of("group", id), keys -> {
            assertEquals(2, keys.size());
            return List.of(BatchKey.of("other", "a"), BatchKey.of("group", "b"));
        }, key -> key, (parent, children) -> assigned.add(children));
        assertEquals(List.of(BatchKey.of("group", "b")), results);
        assertEquals(List.of(List.of(), List.of(), List.of(), results), assigned);
    }

    @Test void missingWriteRollsBackBeforeErrorTranslation() {
        class Manager extends AbstractPlatformTransactionManager {
            boolean active;
            int commits, rollbacks;
            protected Object doGetTransaction() { return this; }
            protected boolean isExistingTransaction(Object tx) { return active; }
            protected void doBegin(Object tx, TransactionDefinition def) { active = true; }
            protected void doCommit(DefaultTransactionStatus s) { commits++; }
            protected void doRollback(DefaultTransactionStatus s) { rollbacks++; }
            protected void doSetRollbackOnly(DefaultTransactionStatus s) {}
        }
        var manager = new Manager();
        var tx = new TransactionTemplate(manager);
        var error = assertThrows(WriteFailureException.class, () -> tx.executeWithoutResult(outer -> {
            tx.executeWithoutResult(b -> assertFalse(b.isNewTransaction()));
            tx.executeWithoutResult(c -> { throw new WriteFailureException(); });
        }));
        assertEquals(1, manager.rollbacks);
        assertEquals(0, manager.commits);
        assertEquals(1, new WriteFailureAdvice().missing(error).errorcode());
    }
}
