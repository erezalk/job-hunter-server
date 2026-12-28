package dev.erezalkalay.jobhunter.calendar;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;

/**
 * The calendar color one user's company keeps: assigned the first time the
 * company shows on the calendar (see {@link CalendarService}) and never
 * changed afterwards. Rows are only inserted, never updated.
 */
@Entity
@Table(name = "company_colors")
@IdClass(CompanyColor.Key.class)
public class CompanyColor {

    /** Composite primary key: one color per company per user. */
    public static class Key implements Serializable {

        private Long userId;
        private Long companyId;

        protected Key() {
        }

        public Key(Long userId, Long companyId) {
            this.userId = userId;
            this.companyId = companyId;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(userId, key.userId) && Objects.equals(companyId, key.companyId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, companyId);
        }
    }

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Id
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    /** A palette key of the web app without the leading "--", e.g. "c4" or "c-cato". */
    @Column(name = "color_key", nullable = false, updatable = false, length = 30)
    private String colorKey;

    protected CompanyColor() {
    }

    public Long getUserId() {
        return userId;
    }

    public Long getCompanyId() {
        return companyId;
    }

    public String getColorKey() {
        return colorKey;
    }
}
