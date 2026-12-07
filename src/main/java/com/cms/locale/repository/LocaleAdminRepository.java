package com.cms.locale.repository;

import com.cms.locale.domain.Locale;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LocaleAdminRepository extends JpaRepository<Locale, String> {

    List<Locale> findAllByOrderByPositionAscCodeAsc();

    List<Locale> findByEnabledTrueOrderByPositionAscCodeAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from Locale l where l.code = :code")
    Optional<Locale> findForUpdate(@Param("code") String code);

    Optional<Locale> findByCodeAndEnabledTrue(String code);

    boolean existsByFallbackCode(String fallbackCode);

    @Query("select coalesce(max(l.position), -1) from Locale l")
    int maxPosition();
}
