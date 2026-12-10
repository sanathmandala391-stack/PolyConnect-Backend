package com.polyconnect.repository;

import com.polyconnect.entity.CareerOpportunity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CareerOpportunityRepository extends JpaRepository<CareerOpportunity, Long> {
    Optional<CareerOpportunity> findByExternalId(String externalId);
    List<CareerOpportunity> findByActiveTrueOrderByFetchedAtDesc(Pageable pageable);
}
