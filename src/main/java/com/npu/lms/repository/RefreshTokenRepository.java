package com.npu.lms.repository;

import com.npu.lms.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Query("select r.id from RefreshToken r where r.tokenHash = :hash")
    Optional<Long> findSessionIdByHash(@Param("hash") String hash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RefreshToken r where r.id = :id")
    Optional<RefreshToken> lockSessionById(@Param("id") Long id);

    boolean existsByIdAndUsernameAndRevokedFalseAndExpiryAfter(Long id, String username, LocalDateTime now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<RefreshToken> findAllByUsername(String username);
}
