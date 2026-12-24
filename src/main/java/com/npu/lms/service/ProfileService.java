package com.npu.lms.service;

import com.npu.lms.dto.ChangePasswordRequest;
import com.npu.lms.dto.ProfileUpdateRequest;
import com.npu.lms.dto.UserDTO;
import com.npu.lms.entity.User;
import com.npu.lms.repository.UserRepository;
import com.npu.lms.security.AccountAccess;
import com.npu.lms.security.TokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProfileService {
    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TokenService tokenService;

    private User currentUser(boolean forUpdate) {
        User principal = AccountAccess.principal();
        var current = forUpdate ? userRepository.lockAccountById(principal.getId())
                : userRepository.findById(principal.getId());
        return AccountAccess.checkCurrent(principal,
                current.orElseThrow(() -> new UsernameNotFoundException("账号已失效")));
    }

    private static UserDTO profile(User user) {
        return new UserDTO(user.getId(), user.getUsername(), user.getName(), user.getRole());
    }

    public UserDTO getUserProfile() {
        return profile(currentUser(false));
    }

    @Transactional
    public UserDTO updateUserProfile(ProfileUpdateRequest request) {
        User user = currentUser(true);
        user.setName(request.getName());
        return profile(userRepository.save(user));
    }

    @Transactional
    public void changePassword(ChangePasswordRequest request) {
        User user = currentUser(true);
        if (request.getOldPassword() == null || !passwordEncoder.matches(request.getOldPassword(), user.getPassword())) {
            throw new BadCredentialsException("旧密码不正确");
        }
        if (request.getNewPassword() == null || request.getNewPassword().isBlank()) {
            throw new BadCredentialsException("新密码不能为空");
        }
        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        user.clearVerificationCode();
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);
        tokenService.revokeAllRefreshTokensForUser(user.getUsername());
    }
}
