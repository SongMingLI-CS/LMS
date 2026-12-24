package com.npu.lms.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.npu.lms.controller.UserController;
import com.npu.lms.dto.UserAdminDTO;
import com.npu.lms.dto.UserUpsertRequest;
import com.npu.lms.entity.User;
import com.npu.lms.repository.UserRepository;
import com.npu.lms.service.EmailService;
import com.npu.lms.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AccountBoundaryTest {
    private final UserRepository users = mock(UserRepository.class);
    private final TokenService tokens = mock(TokenService.class);
    private final EmailService mail = mock(EmailService.class);
    private final UserService service = new UserService();
    private final User operator = account(1L, "manager", "ROLE_SUPERADMIN");
    private final User reader = account(2L, "reader", "ROLE_USER");

    static User account(long id, String name, String role) {
        User user = new User();
        user.setId(id);
        user.setUsername(name);
        user.setRole(role);
        user.setVerified(true);
        user.setTokenVersion(4L);
        return user;
    }

    static void signIn(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
    }

    @BeforeEach
    void init() {
        ReflectionTestUtils.setField(service, "userRepository", users);
        ReflectionTestUtils.setField(service, "events", mock(ApplicationEventPublisher.class));
        ReflectionTestUtils.setField(service, "passwordEncoder", mock(PasswordEncoder.class));
        ReflectionTestUtils.setField(service, "tokenService", tokens);
        ReflectionTestUtils.setField(service, "emailService", mail);
        when(users.lockAccountById(1L)).thenReturn(Optional.of(operator));
        when(users.lockAccountById(2L)).thenReturn(Optional.of(reader));
        when(users.lockAccountByUsername("reader")).thenReturn(Optional.of(reader));
        when(users.lockAccountByEmail("reader@example.invalid")).thenReturn(Optional.of(reader));
        when(users.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        reader.setEmail("reader@example.invalid");
        signIn(operator);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ROLE_ADMIN", "ADROLE_MIN", "SUPERROLE_ADMIN", "role_role_user",
            "BANNED", "ſUPERADMIN", "ADMIN ", "", "DISABLED", "ADMiNROLE_"})
    void unknownOrSplicedRoleNeverGrantsAccess(String input) {
        reader.setRole(input);
        assertTrue(reader.getAuthorities().isEmpty());
        assertFalse(reader.isEnabled());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "ROLE_ADMIN", "user", "role_user", "SuperAdmin", "ROLE_SUPERADMIN"})
    void knownRoleHasOneAuthority(String input) {
        reader.setRole(input);
        assertEquals(1, reader.getAuthorities().size());
        assertTrue(reader.isEnabled());
    }

    @Test
    void unverifiedAccountCannotAuthenticate() {
        reader.setVerified(false);
        assertFalse(reader.isEnabled());
    }

    @Test
    void malformedRoleCannotBeWritten() {
        var request = new UserUpsertRequest();
        request.setRole("SUPERROLE_ADMIN");
        assertThrows(IllegalArgumentException.class, () -> service.updateUser(2L, request));
        assertEquals("ROLE_USER", reader.getRole());
        verify(users, never()).save(any());
    }

    @Test
    void adminCannotChangeAnotherAccount() {
        operator.setRole("ROLE_ADMIN");
        signIn(operator);
        var request = new UserUpsertRequest();
        request.setRole("ROLE_SUPERADMIN");
        assertThrows(AccessDeniedException.class, () -> service.updateUser(2L, request));
        assertThrows(AccessDeniedException.class, () -> service.deleteUser(2L));
        assertThrows(AccessDeniedException.class, () -> service.createUser(request));
        verify(users, never()).save(any());
        verify(users, never()).deleteById(any());
    }

    @Test
    void cannotDemoteOrDisableOneself() {
        var request = new UserUpsertRequest();
        request.setRole("user");
        assertThrows(IllegalArgumentException.class, () -> service.updateUser(1L, request));
        assertThrows(IllegalArgumentException.class, () -> service.deleteUser(1L));
        verify(users, never()).save(any());
        verify(users, never()).deleteById(any());
    }

    @Test
    void rejectRenameEvenWithSimultaneousPasswordChange() {
        var request = new UserUpsertRequest();
        request.setUsername("new-reader");
        request.setPassword("test-input");
        assertThrows(IllegalArgumentException.class, () -> service.updateUser(2L, request));
        assertEquals("reader", reader.getUsername());
        verify(users, never()).save(any());
        verifyNoInteractions(tokens);
    }

    @Test
    void roleChangeInvalidatesExistingSessionsButKeepsTheLoginAndEmail() {
        var request = new UserUpsertRequest();
        request.setRole("admin");
        service.updateUser(2L, request);
        assertEquals("ROLE_ADMIN", reader.getRole());
        assertEquals(5, reader.getTokenVersion());
        assertEquals("reader@example.invalid", reader.getEmail());
        verify(tokens).revokeAllRefreshTokensForUser("reader");
    }

    @Test
    void disablePreservesIdentityAndHistoryAndIsIdempotent() {
        reader.setVerificationCode("123456");
        reader.setVerificationCodeExpiry(LocalDateTime.now().plusMinutes(1));
        service.deleteUser(2L);
        service.deleteUser(2L);
        verify(users, never()).deleteById(any());
        assertEquals("reader", reader.getUsername());
        assertEquals("reader@example.invalid", reader.getEmail());
        assertFalse(reader.isEnabled());
        assertFalse(reader.isVerified());
        assertTrue(reader.getAuthorities().isEmpty());
        assertNull(reader.getVerificationCode());
        assertNull(reader.getVerificationCodeExpiry());
        assertEquals(5, reader.getTokenVersion());
        verify(tokens).revokeAllRefreshTokensForUser("reader");
        verify(users).save(reader);
    }

    @Test
    void disabledAccountCannotReenterThroughVerificationOrResetOrEdit() {
        reader.setRole("DISABLED");
        reader.setVerified(false);
        reader.setVerificationCode("123456");
        reader.setVerificationCodeExpiry(LocalDateTime.now().plusMinutes(1));
        assertThrows(IllegalArgumentException.class, () -> service.verifyUser("reader", "123456"));
        assertThrows(IllegalArgumentException.class, () -> service.performPasswordReset(
                reader.getEmail(), "123456", "synthetic-input"));
        var request = new UserUpsertRequest();
        request.setRole("USER");
        assertThrows(IllegalArgumentException.class, () -> service.updateUser(2L, request));
        verify(users, never()).save(any());
        verifyNoInteractions(mail);
    }

    @Test
    void passwordRecoveryNeverReplacesPendingRegistration() {
        reader.setVerified(false);
        reader.setVerificationCode("123456");
        reader.setVerificationCodeExpiry(LocalDateTime.now().plusMinutes(1));
        service.requestPasswordReset(reader.getEmail());
        assertEquals("123456", reader.getVerificationCode());
        verify(users, never()).save(any());
        verifyNoInteractions(mail);
    }

    @Test
    void noAuthenticationOrDemotedSupervisorCannotEditAccounts() {
        var request = new UserUpsertRequest();
        request.setRole("admin");
        SecurityContextHolder.clearContext();
        assertThrows(AccessDeniedException.class, () -> service.updateUser(2L, request));
        signIn(operator);
        when(users.lockAccountById(1L)).thenReturn(Optional.of(account(1L, "manager", "ROLE_ADMIN")));
        assertThrows(DisabledException.class, () -> service.updateUser(2L, request));
        verify(users, never()).save(any());
    }

    @Test
    void ordinaryAdminCannotReadAdministrativeDirectory() {
        operator.setRole("ADMIN");
        signIn(operator);
        assertThrows(AccessDeniedException.class, service::findAllUsers);
        assertThrows(AccessDeniedException.class, () -> service.findUserById(2L));
        assertThrows(AccessDeniedException.class, () -> service.searchUsers(null, 0, 20, "id,asc"));
        verify(users, never()).findAll();
        verify(users, never()).findById(any());
    }

    @Test
    void cannotRegisterOrCreateAnotherAccountWithReservedNameOrAddress() {
        reader.setRole(User.DISABLED);
        reader.setVerified(false);
        when(users.findByUsername("reader")).thenReturn(Optional.of(reader));
        when(users.findByEmail(reader.getEmail())).thenReturn(Optional.of(reader));
        RegisterRequest register = new RegisterRequest();
        register.setUsername(" reader ");
        register.setEmail("new@example.invalid");
        assertThrows(IllegalArgumentException.class, () -> service.registerUser(register));
        register.setUsername("new");
        register.setEmail(reader.getEmail());
        assertThrows(IllegalArgumentException.class, () -> service.registerUser(register));
        var create = new UserUpsertRequest();
        create.setUsername("reader");
        assertThrows(IllegalArgumentException.class, () -> service.createUser(create));
        verify(users, never()).save(any());
        verifyNoInteractions(mail);
    }

    @Test
    void ordinaryRegistrationCanVerifyExactlyOnceAndResetOnlyAfterward() {
        when(users.lockAccountByUsername("fresh")).thenAnswer(ignored -> Optional.of(reader));
        reader.setUsername("fresh");
        reader.setVerified(false);
        reader.setVerificationCode("123456");
        reader.setVerificationCodeExpiry(LocalDateTime.now().plusMinutes(5));
        assertThrows(IllegalArgumentException.class, () -> service.performPasswordReset(
                reader.getEmail(), "123456", "synthetic"));
        assertTrue(service.verifyUser("fresh", "123456").isEnabled());
        assertNull(reader.getVerificationCode());
        assertThrows(IllegalArgumentException.class, () -> service.verifyUser("fresh", "123456"));
        service.requestPasswordReset(reader.getEmail());
        String reset = reader.getVerificationCode();
        assertNotNull(reset);
        assertThrows(IllegalArgumentException.class, () -> service.verifyUser("fresh", reset));
        service.performPasswordReset(reader.getEmail(), reset, "synthetic");
        assertNull(reader.getVerificationCode());
        assertEquals(5L, reader.getTokenVersion());
        assertThrows(IllegalArgumentException.class, () -> service.performPasswordReset(
                reader.getEmail(), reset, "synthetic"));
        verify(tokens).revokeAllRefreshTokensForUser("fresh");
    }

    @Test
    void profileOnlyEditPreservesRoleAndOmittedFieldsAndRevokesNoSession() {
        reader.setRole("USER");
        var edit = new UserUpsertRequest();
        edit.setUsername("reader");
        edit.setName("Display");
        edit.setRole("user");
        service.updateUser(2L, edit);
        assertEquals("Display", reader.getName());
        assertEquals("reader@example.invalid", reader.getEmail());
        assertEquals(4L, reader.getTokenVersion());
        verifyNoInteractions(tokens);
    }

    @Test
    void changingEmailInvalidatesTheOldResetCode() {
        reader.setVerificationCode("123456");
        reader.setVerificationCodeExpiry(LocalDateTime.now().plusMinutes(1));
        var request = new UserUpsertRequest();
        request.setEmail("other@example.invalid");
        service.updateUser(2L, request);
        assertNull(reader.getVerificationCode());
        assertNull(reader.getVerificationCodeExpiry());
        assertEquals("other@example.invalid", reader.getEmail());
    }

    @Test
    void changingPasswordAndRoleTogetherAdvancesVersionOnlyOnce() {
        var change = new UserUpsertRequest();
        change.setPassword("new-synthetic-value");
        change.setRole("admin");
        service.updateUser(2L, change);
        assertEquals(5L, reader.getTokenVersion());
        verify(tokens).revokeAllRefreshTokensForUser("reader");
    }

    @Test
    void noCredentialFieldsAreSerializedAndAdminSeesDisabledState() {
        reader.setVerificationCode("synthetic");
        reader.setVerificationCodeExpiry(LocalDateTime.now().plusMinutes(1));
        var mapper = new ObjectMapper();
        var publicFields = mapper.valueToTree(reader);
        assertEquals(4, publicFields.size());
        for (String name : new String[]{"id", "username", "name", "role"}) {
            assertTrue(publicFields.has(name));
        }
        service.deleteUser(2L);
        var adminFields = mapper.valueToTree(UserAdminDTO.from(reader));
        assertEquals(7, adminFields.size());
        assertTrue(adminFields.get("disabled").asBoolean());
        assertFalse(adminFields.get("verified").asBoolean());
        assertEquals("DISABLED", adminFields.get("role").asText());
        assertTrue(adminFields.has("email"));
    }

    @Test
    void apiUserManagementRestrictedToSuperadmin() {
        var policy = UserController.class.getAnnotation(PreAuthorize.class);
        assertNotNull(policy);
        assertFalse(policy.value().contains("'ROLE_ADMIN'"));
        assertTrue(policy.value().contains("SUPERADMIN"));
    }
}
