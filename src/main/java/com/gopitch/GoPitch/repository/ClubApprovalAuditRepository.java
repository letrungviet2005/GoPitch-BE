package com.gopitch.GoPitch.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gopitch.GoPitch.domain.ClubApprovalAudit;

public interface ClubApprovalAuditRepository extends JpaRepository<ClubApprovalAudit, Long> {
    List<ClubApprovalAudit> findByClubIdOrderByDecidedAtDesc(Long clubId);
}
