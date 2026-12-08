package dev.erezalkalay.jobhunter.calendar;

import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Company colors are user-owned; every lookup is scoped to the owner (no unscoped finders). */
public interface CompanyColorRepository extends Repository<CompanyColor, CompanyColor.Key> {

    List<CompanyColor> findAllByUserId(Long userId);

    /**
     * Gives the company its color unless it already has one: a concurrent
     * request that assigned one first wins, and an existing color is never
     * overwritten. The composite foreign key refuses another user's company.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "INSERT INTO company_colors (user_id, company_id, color_key) VALUES (:userId, :companyId, :colorKey) "
            + "ON CONFLICT (user_id, company_id) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("userId") Long userId, @Param("companyId") Long companyId, @Param("colorKey") String colorKey);
}
