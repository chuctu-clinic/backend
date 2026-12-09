package vn.chuctu.clinic.duty;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;

public interface DutyShiftRepository extends JpaRepository<DutyShift, Long> {

    List<DutyShift> findByDutyDateBetween(LocalDate from, LocalDate to);

    List<DutyShift> findByDutyDateAndShift(LocalDate date, String shift);

    @Modifying
    void deleteByDutyDateAndShift(LocalDate date, String shift);
}
