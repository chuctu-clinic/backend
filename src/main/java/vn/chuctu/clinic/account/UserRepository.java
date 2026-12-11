package vn.chuctu.clinic.account;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<User, Long> {

    /** Tài khoản Người dùng dùng số này (số chỉ duy nhất trong Người dùng; số của nhân viên chỉ để liên lạc). */
    @Query("select u from User u where u.phone = :phone and u.role = 'USER'")
    Optional<User> findUserByPhone(@Param("phone") String phone);

    @Query("select count(u) > 0 from User u where u.phone = :phone and u.role = 'USER'")
    boolean existsUserByPhone(@Param("phone") String phone);

    // Email chỉ duy nhất trong từng loại tài khoản (Người dùng / nội bộ): một người có thể dùng cùng email cho cả hai.

    /** Tài khoản nội bộ có email này (đăng nhập nội bộ, quên mật khẩu). */
    @Query("select u from User u where u.email = :email and u.role <> 'USER'")
    Optional<User> findStaffByEmail(@Param("email") String email);

    @Query("select count(u) > 0 from User u where u.email = :email and u.role <> 'USER' and (:excludeId is null or u.id <> :excludeId)")
    boolean existsStaffEmail(@Param("email") String email, @Param("excludeId") Long excludeId);

    @Query("select count(u) > 0 from User u where u.email = :email and u.role = 'USER' and (:excludeId is null or u.id <> :excludeId)")
    boolean existsUserEmail(@Param("email") String email, @Param("excludeId") Long excludeId);

    /** Nhân viên đang hoạt động của một vai trò, để chọn người phụ trách bệnh nhân. */
    List<User> findByRoleAndActiveTrueOrderByFullNameAsc(String role);

    /** Tài khoản đang hoạt động thuộc các vai trò cho trước (xếp lịch trực). */
    List<User> findByRoleInAndActiveTrue(Collection<String> roles);

    /** Chỉ cập nhật họ tên, không ghi đè các cột khác mà thao tác khác có thể vừa đổi. */
    @Transactional
    @Modifying
    @Query("update User u set u.fullName = :fullName, u.updatedAt = :now where u.id = :id")
    int updateFullName(@Param("id") Long id, @Param("fullName") String fullName, @Param("now") Instant now);

    @Transactional
    @Modifying
    @Query("update User u set u.email = :email, u.updatedAt = :now where u.id = :id")
    int updateEmail(@Param("id") Long id, @Param("email") String email, @Param("now") Instant now);

    /**
     * Đặt mật khẩu mới và bỏ yêu cầu đổi mật khẩu tạm, chỉ khi mật khẩu vẫn là {@code oldHash}: hai yêu cầu đặt lại cùng
     * lúc thì chỉ một cái thắng. Trả 0 nếu mật khẩu đã đổi.
     */
    @Transactional
    @Modifying
    @Query("update User u set u.passwordHash = :hash, u.mustChangePassword = false, u.updatedAt = :now "
            + "where u.id = :id and u.passwordHash = :oldHash")
    int resetPassword(@Param("id") Long id, @Param("hash") String hash, @Param("oldHash") String oldHash,
            @Param("now") Instant now);

    /** Ghi lần đăng nhập gần nhất, không đè các cột khác (admin có thể vừa khoá, đổi vai trò hay cấp mật khẩu tạm). */
    @Transactional
    @Modifying
    @Query("update User u set u.lastLoginAt = :now, u.updatedAt = :now where u.id = :id")
    int recordLogin(@Param("id") Long id, @Param("now") Instant now);

    @Query("select count(u) > 0 from User u where u.phone = :phone and u.role = 'USER' and u.id <> :id")
    boolean existsUserByPhoneAndIdNot(@Param("phone") String phone, @Param("id") Long id);

    /**
     * Danh sách tài khoản cho Admin. {@code pattern} là mẫu LIKE đã escape (Likes.contains) hoặc null; dấu escape ghi rõ là gạch
     * chéo ngược vì Hibernate mặc định gửi {@code escape ''}. role và active null nghĩa là không lọc.
     */
    @Query("select u from User u where (:pattern is null or u.fullName like :pattern escape '\\' "
            + "or u.phone like :pattern escape '\\' or u.email like :pattern escape '\\') "
            + "and (:role is null or u.role = :role) and (:active is null or u.active = :active)")
    Page<User> search(@Param("pattern") String pattern, @Param("role") String role, @Param("active") Boolean active,
            Pageable pageable);

    @Query("select u.role, count(u) from User u group by u.role")
    List<Object[]> roleCounts();

    /** Khoá hoặc mở khoá: chỉ ghi cột is_active, không đè lần đăng nhập hay thông tin người dùng vừa sửa. */
    @Transactional
    @Modifying
    @Query("update User u set u.active = :active, u.updatedAt = :now where u.id = :id")
    int setActive(@Param("id") Long id, @Param("active") boolean active, @Param("now") Instant now);

    /** Như setActive, nhưng không ghi nếu đích là Quản trị viên mà thao tác chưa qua mã xác nhận (AdminStepUp). */
    @Transactional
    @Modifying
    @Query("update User u set u.active = :active, u.updatedAt = :now where u.id = :id and (:confirmed = true or u.role <> 'ADMIN')")
    int setActiveGuarded(@Param("id") Long id, @Param("active") boolean active, @Param("now") Instant now,
            @Param("confirmed") boolean confirmed);

    /** Đọc và khoá dòng tới hết giao dịch: vai trò không đổi giữa lúc kiểm và lúc ghi. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findForUpdate(@Param("id") Long id);

    /** Admin cấp mật khẩu tạm: chỉ ghi mật khẩu và cờ phải đổi mật khẩu. */
    @Transactional
    @Modifying
    @Query("update User u set u.passwordHash = :hash, u.mustChangePassword = true, u.updatedAt = :now where u.id = :id")
    int setTempPassword(@Param("id") Long id, @Param("hash") String hash, @Param("now") Instant now);

    /** Như setTempPassword, nhưng không ghi nếu đích là Quản trị viên mà thao tác chưa qua mã xác nhận. */
    @Transactional
    @Modifying
    @Query("update User u set u.passwordHash = :hash, u.mustChangePassword = true, u.updatedAt = :now "
            + "where u.id = :id and (:confirmed = true or u.role <> 'ADMIN')")
    int setTempPasswordGuarded(@Param("id") Long id, @Param("hash") String hash, @Param("now") Instant now,
            @Param("confirmed") boolean confirmed);
}
