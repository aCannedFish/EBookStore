package com.ebook.backend.service.impl;

import com.ebook.backend.dto.UserLoginRequest;
import com.ebook.backend.dto.UserProfileUpdateRequest;
import com.ebook.backend.dto.UserRegisterRequest;
import com.ebook.backend.dto.UserResponse;
import com.ebook.backend.entity.User;
import com.ebook.backend.exception.ResourceNotFoundException;
import com.ebook.backend.recommend.SocialGraphService;
import com.ebook.backend.repository.UserRepository;
import com.ebook.backend.review.ReviewService;
import com.ebook.backend.service.UserService;
import com.ebook.backend.service.support.AdminGuard;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * {@link UserService} 的 Spring 实现。
 */
@Service
public class UserServiceImpl implements UserService {

    private final UserRepository userRepository;
    private final SocialGraphService socialGraphService;
    private final ReviewService reviewService;

    public UserServiceImpl(UserRepository userRepository) {
        this.userRepository = userRepository;
        this.socialGraphService = null;
        this.reviewService = null;
    }

    @Autowired
    public UserServiceImpl(
            UserRepository userRepository,
            ObjectProvider<SocialGraphService> socialGraphProvider,
            ObjectProvider<ReviewService> reviewProvider) {
        this.userRepository = userRepository;
        this.socialGraphService = socialGraphProvider == null ? null : socialGraphProvider.getIfAvailable();
        this.reviewService = reviewProvider == null ? null : reviewProvider.getIfAvailable();
    }

    @Override
    public UserResponse register(UserRegisterRequest request) {
        userRepository.findByUsername(request.getUsername()).ifPresent(user -> {
            throw new IllegalArgumentException("username already exists");
        });
        userRepository.findByEmail(request.getEmail()).ifPresent(user -> {
            throw new IllegalArgumentException("email already exists");
        });

        User user = new User();
        user.setUsername(request.getUsername());
        user.setPassword(request.getPassword());
        user.setEmail(request.getEmail());
        user.setSignature(request.getSignature() == null ? "" : request.getSignature());
        // 注册不接受客户端指定管理员等级，避免伪造权限。
        user.setLevel("普通用户");
        user.setEnabled(true);

        User saved = userRepository.save(user);
        if (socialGraphService != null) {
            socialGraphService.syncUser(saved.getUsername(), saved.getUsername());
        }
        return toResponse(saved);
    }

    @Override
    public UserResponse login(UserLoginRequest request) {
        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new IllegalArgumentException("invalid username or password"));
        if (Boolean.FALSE.equals(user.getEnabled())) {
            throw new IllegalArgumentException("您的账号已经被禁用");
        }
        if (!user.getPassword().equals(request.getPassword())) {
            throw new IllegalArgumentException("invalid username or password");
        }
        return toResponse(user);
    }

    @Override
    public UserResponse getById(Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("user not found: " + id));
        return toResponse(user);
    }

    @Override
    public UserResponse updateProfile(Long id, UserProfileUpdateRequest request) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("user not found: " + id));

        String oldUsername = user.getUsername();
        Optional<User> byUsername = userRepository.findByUsername(request.getUsername());
        if (byUsername.isPresent() && !byUsername.get().getId().equals(id)) {
            throw new IllegalArgumentException("username already exists");
        }

        Optional<User> byEmail = userRepository.findByEmail(request.getEmail());
        if (byEmail.isPresent() && !byEmail.get().getId().equals(id)) {
            throw new IllegalArgumentException("email already exists");
        }

        user.setUsername(request.getUsername());
        user.setEmail(request.getEmail());
        user.setSignature(request.getSignature() == null ? "" : request.getSignature());

        User saved = userRepository.save(user);
        if (!oldUsername.equals(saved.getUsername())) {
            if (socialGraphService != null) {
                socialGraphService.renameUser(oldUsername, saved.getUsername());
            }
            if (reviewService != null) {
                reviewService.renameAuthor(oldUsername, saved.getUsername());
            }
        }
        return toResponse(saved);
    }

    @Override
    public List<UserResponse> listAllForAdmin(Long operatorId) {
        AdminGuard.ensureAdmin(userRepository, operatorId);
        return userRepository.findAll()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    public UserResponse setEnabled(Long operatorId, Long userId, boolean enabled) {
        AdminGuard.ensureAdmin(userRepository, operatorId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("user not found: " + userId));
        if (AdminGuard.isAdmin(user) && !enabled) {
            throw new IllegalArgumentException("cannot disable admin account");
        }
        user.setEnabled(enabled);
        return toResponse(userRepository.save(user));
    }

    private UserResponse toResponse(User user) {
        UserResponse response = new UserResponse();
        response.setId(user.getId());
        response.setUsername(user.getUsername());
        response.setEmail(user.getEmail());
        response.setSignature(user.getSignature());
        response.setLevel(user.getLevel());
        response.setEnabled(user.getEnabled());
        response.setAdmin(AdminGuard.isAdmin(user));
        return response;
    }
}
