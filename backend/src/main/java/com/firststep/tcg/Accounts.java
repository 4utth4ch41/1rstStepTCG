package com.firststep.tcg;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface Accounts extends JpaRepository<Account,Long> {
 Optional<Account> findByEmail(String email);
 @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
 @org.springframework.data.jpa.repository.Query("select a from Account a where a.email = :email")
 Optional<Account> findForCartUpdate(@org.springframework.data.repository.query.Param("email") String email);
 @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
 @org.springframework.data.jpa.repository.Query("select a from Account a where a.id = :id")
 Optional<Account> findForOrderUpdate(@org.springframework.data.repository.query.Param("id") Long id);
}
