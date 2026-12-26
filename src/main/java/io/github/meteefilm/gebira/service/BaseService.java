package io.github.meteefilm.gebira.service;

import io.github.meteefilm.gebira.dao.BaseDAO;
import java.io.Serializable;
import java.util.List;
import java.util.Optional;

/** Concrete services define the public operations and their transaction boundaries. */
public abstract class BaseService<T, ID extends Serializable, D extends BaseDAO<T, ID>> {

    protected D dao;

    /** For generated subclasses with Spring method injection. */
    protected BaseService() {}

    protected BaseService(D dao) {
        this.dao = dao;
    }

    protected Optional<T> findEntityById(ID id) {
        return Optional.ofNullable(dao.findById(id));
    }

    protected List<T> findAll() {
        return dao.findAll();
    }

    protected void insert(T entity) {
        dao.persist(entity);
    }

    protected void update(T entity) {
        dao.update(entity);
    }

    protected void delete(T entity) {
        dao.delete(entity);
    }
}
