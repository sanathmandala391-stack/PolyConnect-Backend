package com.polyconnect.security;

import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.User;
import com.polyconnect.repository.UserRepository;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;
    private final CacheManager cacheManager;

    public CustomUserDetailsService(UserRepository userRepository, CacheManager cacheManager) {
        this.userRepository = userRepository;
        this.cacheManager = cacheManager;
    }

    @Override
    @Cacheable(cacheNames = CacheConfig.AUTH_USERS_CACHE, key = "#usernameOrEmail")
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String usernameOrEmail) throws UsernameNotFoundException {
        User user = userRepository.findByUsernameOrEmailWithOrg(usernameOrEmail)
            .orElseThrow(() -> new UsernameNotFoundException("User not found with identifier: " + usernameOrEmail));

        return UserPrincipal.create(user);
    }

    @Transactional(readOnly = true)
    public UserDetails loadUserById(Long id) {
        User user = userRepository.findByIdWithOrg(id)
            .orElseThrow(() -> new UsernameNotFoundException("User not found with id: " + id));

        return UserPrincipal.create(user);
    }

    /**
     * Immediately invalidates cached auth principal when account status or role changes.
     */
    public void evictUserCache(String username, String email) {
        Cache cache = cacheManager.getCache(CacheConfig.AUTH_USERS_CACHE);
        if (cache == null) return;
        if (username != null && !username.isBlank()) cache.evict(username);
        if (email != null && !email.isBlank()) cache.evict(email);
    }
}
