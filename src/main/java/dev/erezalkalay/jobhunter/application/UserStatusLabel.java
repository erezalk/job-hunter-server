package dev.erezalkalay.jobhunter.application;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;

/**
 * One user's own display name for one Board column (application status). Only
 * the name differs: the status code stays the identity everywhere. Absent row
 * means the column shows the status's default {@link ApplicationStatus#getLabel()
 * label}, so a row exists only for a non-blank name that differs from it.
 */
@Entity
@Table(name = "user_status_labels")
@IdClass(UserStatusLabel.Key.class)
public class UserStatusLabel {

    public static final int LABEL_MAX_LENGTH = 100;

    /** Composite primary key: one name per status per user. */
    public static class Key implements Serializable {

        private Long userId;
        private String statusCode;

        protected Key() {
        }

        public Key(Long userId, String statusCode) {
            this.userId = userId;
            this.statusCode = statusCode;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(userId, key.userId) && Objects.equals(statusCode, key.statusCode);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, statusCode);
        }
    }

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Id
    @Column(name = "status_code", nullable = false, updatable = false)
    private String statusCode;

    /** Trimmed, never empty, never equal to the default label (see {@link StatusLabelService}). */
    @Column(nullable = false, length = LABEL_MAX_LENGTH)
    private String label;

    protected UserStatusLabel() {
    }

    public UserStatusLabel(Long userId, String statusCode, String label) {
        this.userId = userId;
        this.statusCode = statusCode;
        this.label = label;
    }

    void rename(String label) {
        this.label = label;
    }

    public Long getUserId() {
        return userId;
    }

    public String getStatusCode() {
        return statusCode;
    }

    public String getLabel() {
        return label;
    }
}
