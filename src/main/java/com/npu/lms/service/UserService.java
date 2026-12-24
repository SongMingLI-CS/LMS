package com.npu.lms.service;

import com.npu.lms.dto.UserUpsertRequest;
import com.npu.lms.entity.User;
import com.npu.lms.repository.UserRepository;
import com.npu.lms.security.AccountAccess;
import com.npu.lms.security.AccountRole;
import com.npu.lms.security.RegisterRequest;
import com.npu.lms.security.TokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
public class UserService {
    public static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> SORTABLE_FIELDS = Set.of("id", "username", "name", "role", "email");
    private final SecureRandom random = new SecureRandom();

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private EmailService emailService;

    @Autowired
    private TokenService tokenService;

    @Transactional
    public User registerUser(RegisterRequest request) {
        String username = requireUsername(request.getUsername());
        String email = normalizeEmail(request.getEmail());
        if (email == null) {
            throw new IllegalArgumentException("请输入邮箱");
        }
        rejectDuplicates(username, email);
        User user = new User();
        user.setUsername(username);
        user.setName(request.getName());
        user.setEmail(email);
        user.setPassword(encodePassword(request.getPassword()));
        user.setRole(AccountRole.USER.authority());
        user.setVerified(false);
        String code = prepareCode(user);
        User saved = userRepository.save(user);
        emailService.sendSimpleEmail(email, "LMS 系统 - 欢迎注册",
                "感谢您注册 LMS 系统！\n\n您的 6 位验证码是 " + code + "，有效期 15 分钟。");
        return saved;
    }

    @Transactional
    public User verifyUser(String username, String code) {
        User user = userRepository.lockAccountByUsername(requireUsername(username))
                .orElseThrow(() -> new IllegalArgumentException("账户无法激活，请核对注册信息"));
        // 只有自助注册的待激活读者能消费注册验证码。停用、已验证及异常角色均拒绝。
        if (user.isVerified() || AccountRole.parse(user.getRole()).orElse(null) != AccountRole.USER) {
            throw new IllegalArgumentException("账户无法激活，请核对注册信息");
        }
        requireValidCode(user, code);
        user.setVerified(true);
        user.clearVerificationCode();
        return userRepository.save(user);
    }

    public List<User> findAllUsers() {
        AccountAccess.supervisor();
        return userRepository.findAll();
    }

    public Page<User> searchUsers(String q, int page, int size, String sort) {
        AccountAccess.supervisor();
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.max(page, 0);
        String[] parts = sort == null ? new String[]{"id"} : sort.split(",", -1);
        String requested = parts[0].trim();
        String field = SORTABLE_FIELDS.contains(requested) ? requested : "id";
        Sort.Direction direction = (parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()))
                ? Sort.Direction.DESC : Sort.Direction.ASC;
        String keyword = (q == null || q.isBlank()) ? null : q.trim();
        return userRepository.searchUsers(keyword, PageRequest.of(safePage, safeSize, Sort.by(direction, field)));
    }

    public User findUserById(Long id) {
        AccountAccess.supervisor();
        return userRepository.findById(id).orElse(null);
    }

    @Transactional
    public User createUser(UserUpsertRequest request) {
        User actor = AccountAccess.supervisor();
        lockSupervisor(actor);
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String username = requireUsername(request.getUsername());
        String email = normalizeEmail(request.getEmail());
        var role = request.getRole() == null ? AccountRole.USER : requireRole(request.getRole());
        rejectDuplicates(username, email);
        User user = new User();
        user.setUsername(username);
        user.setName(request.getName());
        user.setEmail(email);
        user.setPassword(encodePassword(request.getPassword()));
        user.setRole(role.authority());
        user.setVerified(true);
        return userRepository.save(user);
    }

    @Transactional
    public User updateUser(Long id, UserUpsertRequest request) {
        User actor = AccountAccess.supervisor();
        User user = lockTarget(actor, id).orElseThrow(() -> new IllegalArgumentException("未找到用户"));
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (user.isDisabled()) {
            throw new IllegalArgumentException("该账号已停用，无法编辑");
        }
        if (request.getUsername() != null && !request.getUsername().equals(user.getUsername())) {
            throw new IllegalArgumentException("登录名不可修改，请修改显示名");
        }

        var priorRole = AccountRole.parse(user.getRole()).orElse(null);
        var role = request.getRole() == null ? priorRole : requireRole(request.getRole());
        if (role == null) {
            throw new IllegalArgumentException("请选择有效角色");
        }
        boolean changingRole = role != priorRole;
        if (actor.getId().equals(id) && changingRole) {
            throw new IllegalArgumentException("不能修改自己的角色");
        }

        String email = request.hasEmail() ? normalizeEmail(request.getEmail()) : user.getEmail();
        boolean changingEmail = !Objects.equals(email, user.getEmail());
        boolean changingPassword = request.getPassword() != null && !request.getPassword().isEmpty();
        if (!user.isVerified() && (changingRole || changingEmail || changingPassword)) {
            throw new IllegalArgumentException("请待账号激活后再修改角色、邮箱或密码");
        }
        if (changingEmail && email != null && userRepository.findByEmail(email)
                .filter(other -> !id.equals(other.getId())).isPresent()) {
            throw new IllegalArgumentException("邮箱已被使用");
        }
        if (changingPassword) {
            user.setPassword(encodePassword(request.getPassword()));
        }
        if (request.hasName()) {
            user.setName(request.getName());
        }
        user.setEmail(email);
        user.setRole(role.authority());
        if (changingEmail || changingPassword || changingRole) {
            user.clearVerificationCode();
        }
        if (changingPassword || changingRole) {
            revokeSessions(user);
        }
        return userRepository.save(user);
    }

    record AccountDisabled(Long userId) {}

    /** 保留用户主键、用户名、邮箱和借阅关联。重复停用不再增加会话版本。 */
    @Transactional
    public boolean deleteUser(Long id) {
        User actor = AccountAccess.supervisor();
        if (actor.getId().equals(id)) {
            throw new IllegalArgumentException("不能停用自己的账号");
        }
        var target = lockTarget(actor, id);
        if (target.isEmpty()) {
            return false;
        }
        User user = target.get();
        if (!user.isDisabled()) {
            user.setRole(User.DISABLED);
            user.setVerified(false);
            user.clearVerificationCode();
            revokeSessions(user);
            userRepository.save(user);
            events.publishEvent(new AccountDisabled(id));
        }
        return true;
    }

    @Transactional
    public void requestPasswordReset(String email) {
        String normalized = normalizeEmail(email);
        if (normalized == null) {
            return;
        }
        // 未注册、待激活和停用账号均使用相同外部响应，不覆盖注册验证码。
        userRepository.lockAccountByEmail(normalized).filter(User::isEnabled).ifPresent(user -> {
            String code = prepareCode(user);
            userRepository.save(user);
            emailService.sendSimpleEmail(user.getEmail(), "LMS 系统 - 密码重置请求",
                    "您的 6 位密码重置码是 " + code + "，有效期 15 分钟。如非本人操作，请忽略此邮件。");
        });
    }

    @Transactional
    public void performPasswordReset(String email, String code, String newPassword) {
        String normalized = normalizeEmail(email);
        if (normalized == null) {
            throw invalidCode();
        }
        User user = userRepository.lockAccountByEmail(normalized)
                .filter(User::isEnabled).orElseThrow(UserService::invalidCode);
        requireValidCode(user, code);
        user.setPassword(encodePassword(newPassword));
        user.clearVerificationCode();
        revokeSessions(user);
        userRepository.save(user);
    }

    private void revokeSessions(User user) {
        user.setTokenVersion(user.getTokenVersion() + 1);
        tokenService.revokeAllRefreshTokensForUser(user.getUsername());
    }

    /** 两位管理员同时操作彼此账号时，按主键升序锁住操作者和目标。 */
    private Optional<User> lockTarget(User actor, Long id) {
        if (id == null) {
            throw new IllegalArgumentException("用户编号不能为空");
        }
        if (id < actor.getId()) {
            var target = userRepository.lockAccountById(id);
            lockSupervisor(actor);
            return target;
        }
        User current = lockSupervisor(actor);
        return id.equals(actor.getId()) ? Optional.of(current) : userRepository.lockAccountById(id);
    }

    private User lockSupervisor(User actor) {
        User current = userRepository.lockAccountById(actor.getId())
                .orElseThrow(() -> new AccessDeniedException("管理员账号已失效"));
        return AccountAccess.checkCurrent(actor, current);
    }

    private static String requireUsername(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        return value.strip();
    }

    private static String normalizeEmail(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private void rejectDuplicates(String username, String email) {
        if (userRepository.findByUsername(username).isPresent()) {
            throw new IllegalArgumentException("用户名已存在");
        }
        if (email != null && userRepository.findByEmail(email).isPresent()) {
            throw new IllegalArgumentException("邮箱已被使用");
        }
    }

    private String encodePassword(String password) {
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("密码不能为空");
        }
        return passwordEncoder.encode(password);
    }

    private static AccountRole requireRole(String value) {
        return AccountRole.parse(value).orElseThrow(() -> new IllegalArgumentException("请选择有效角色"));
    }

    private String prepareCode(User user) {
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        user.setVerificationCode(code);
        user.setVerificationCodeExpiry(LocalDateTime.now().plusMinutes(15));
        return code;
    }

    private static void requireValidCode(User user, String code) {
        if (code == null || code.isBlank() || !code.equals(user.getVerificationCode())
                || user.getVerificationCodeExpiry() == null
                || !user.getVerificationCodeExpiry().isAfter(LocalDateTime.now())) {
            throw invalidCode();
        }
    }

    private static IllegalArgumentException invalidCode() {
        return new IllegalArgumentException("验证码无效或已过期");
    }
}
