package dev.erezalkalay.jobhunter.application;

import java.util.List;
import org.springframework.data.repository.Repository;

/** Custom column names are user-owned; every lookup is scoped to the owner (no unscoped finders). */
public interface UserStatusLabelRepository extends Repository<UserStatusLabel, UserStatusLabel.Key> {

    List<UserStatusLabel> findAllByUserId(Long userId);

    UserStatusLabel save(UserStatusLabel label);

    void delete(UserStatusLabel label);

    void flush();
}
