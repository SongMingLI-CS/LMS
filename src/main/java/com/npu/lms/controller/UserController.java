package com.npu.lms.controller;

import com.npu.lms.dto.UserAdminDTO;
import com.npu.lms.dto.UserUpsertRequest;
import com.npu.lms.entity.User;
import com.npu.lms.service.UserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/users")
@PreAuthorize("hasRole('SUPERADMIN')")
public class UserController {
    @Autowired
    private UserService userService;

    @GetMapping
    public ResponseEntity<List<UserAdminDTO>> getAllUsers() {
        return ResponseEntity.ok(userService.findAllUsers().stream().map(UserAdminDTO::from).toList());
    }

    @GetMapping("/search")
    public ResponseEntity<Page<UserAdminDTO>> searchUsers(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "id,asc") String sort) {
        return ResponseEntity.ok(userService.searchUsers(q, page, size, sort).map(UserAdminDTO::from));
    }

    @GetMapping("/{id}")
    public ResponseEntity<UserAdminDTO> getUserById(@PathVariable Long id) {
        User user = userService.findUserById(id);
        return user == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(UserAdminDTO.from(user));
    }

    @PostMapping
    public ResponseEntity<UserAdminDTO> createUser(@RequestBody UserUpsertRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(UserAdminDTO.from(userService.createUser(request)));
    }

    @PutMapping("/{id}")
    public ResponseEntity<UserAdminDTO> updateUser(@PathVariable Long id, @RequestBody UserUpsertRequest request) {
        return ResponseEntity.ok(UserAdminDTO.from(userService.updateUser(id, request)));
    }

    /** 保留旧客户端的 DELETE 路径与响应，服务器仅停用账号。 */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteUser(@PathVariable Long id) {
        return userService.deleteUser(id) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }
}
