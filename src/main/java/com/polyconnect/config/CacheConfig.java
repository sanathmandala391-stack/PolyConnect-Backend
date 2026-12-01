package com.polyconnect.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.List;

/**
 * Bounded Caffeine cache configuration.
 * - authUsers: 60s short TTL per-user principal cache (evicted immediately on status change).
 * - Public non-sensitive reference data: 15-30m TTL (never mixes private student data across users).
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String AUTH_USERS_CACHE = "authUsers";
    public static final String PUBLIC_COLLEGES_CACHE = "publicColleges";
    public static final String PUBLIC_BRANCHES_CACHE = "publicBranches";
    public static final String PUBLIC_ANNOUNCEMENTS_CACHE = "publicAnnouncements";
    public static final String COURSES_CACHE = "courses";
    public static final String COLLEGE_COURSES_CACHE = "collegeCourses";
    public static final String SBTET_DISCOVERY_CACHE = "sbtetDiscovery";
    public static final String SBTET_CIRCULARS_CACHE = "sbtetCirculars";

    @Bean
    public CacheManager cacheManager() {
        SimpleCacheManager manager = new SimpleCacheManager();
        manager.setCaches(List.of(
            buildCache(AUTH_USERS_CACHE, Duration.ofSeconds(60), 5000),
            buildCache(PUBLIC_COLLEGES_CACHE, Duration.ofMinutes(30), 20),
            buildCache(PUBLIC_BRANCHES_CACHE, Duration.ofMinutes(30), 20),
            buildCache(PUBLIC_ANNOUNCEMENTS_CACHE, Duration.ofMinutes(5), 50),
            buildCache(COURSES_CACHE, Duration.ofMinutes(30), 20),
            buildCache(COLLEGE_COURSES_CACHE, Duration.ofMinutes(30), 200),
            buildCache(SBTET_DISCOVERY_CACHE, Duration.ofMinutes(15), 100),
            buildCache(SBTET_CIRCULARS_CACHE, Duration.ofMinutes(15), 10)
        ));
        return manager;
    }

    private CaffeineCache buildCache(String name, Duration ttl, long maxSize) {
        return new CaffeineCache(name, Caffeine.newBuilder()
            .expireAfterWrite(ttl)
            .maximumSize(maxSize)
            .recordStats()
            .build());
    }
}
