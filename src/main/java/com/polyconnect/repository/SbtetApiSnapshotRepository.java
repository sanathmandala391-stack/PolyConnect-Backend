package com.polyconnect.repository;

import com.polyconnect.entity.SbtetApiSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface SbtetApiSnapshotRepository extends JpaRepository<SbtetApiSnapshot, Long> {
    Optional<SbtetApiSnapshot> findByEndpointKeyAndRequestKey(String endpointKey, String requestKey);
    Optional<SbtetApiSnapshot> findTopByEndpointKeyOrderByUpdatedAtDesc(String endpointKey);
    long countByEndpointKey(String endpointKey);
}
