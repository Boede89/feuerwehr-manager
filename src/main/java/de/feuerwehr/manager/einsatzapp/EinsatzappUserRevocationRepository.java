package de.feuerwehr.manager.einsatzapp;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface EinsatzappUserRevocationRepository
        extends JpaRepository<EinsatzappUserRevocation, EinsatzappUserRevocation.Key> {

    boolean existsByUserId(long userId);

    boolean existsByUserIdAndUnitId(long userId, long unitId);

    @Modifying
    @Transactional
    void deleteByUserIdAndUnitId(long userId, long unitId);

    @Query("""
            SELECT r FROM EinsatzappUserRevocation r
            JOIN FETCH r.user u
            WHERE r.unitId = :unitId
            ORDER BY u.displayName ASC, u.username ASC
            """)
    List<EinsatzappUserRevocation> findByUnitIdWithUser(@Param("unitId") long unitId);
}
