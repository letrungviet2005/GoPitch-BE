package com.gopitch.GoPitch.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gopitch.GoPitch.domain.Bill;
import com.gopitch.GoPitch.domain.Calender;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.Pitch;
import com.gopitch.GoPitch.domain.PitchPrice;
import com.gopitch.GoPitch.domain.Placed;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.BillRepository;
import com.gopitch.GoPitch.repository.CalenderRepository;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.repository.PitchPriceRepository;
import com.gopitch.GoPitch.repository.PitchRepository;
import com.gopitch.GoPitch.repository.PlacedRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.ResourceNotFoundException;

@Service
public class CalenderService {

    private final CalenderRepository calenderRepository;
    private final BillRepository billRepository;
    private final PlacedRepository placedRepository;
    private final UserRepository userRepository;
    private final ClubRepository clubRepository;
    private final PitchRepository pitchRepository;
    private final PitchPriceRepository pitchPriceRepository;

    public CalenderService(CalenderRepository calenderRepository,
            BillRepository billRepository,
            PlacedRepository placedRepository,
            UserRepository userRepository,
            ClubRepository clubRepository,
            PitchRepository pitchRepository,
            PitchPriceRepository pitchPriceRepository) {
        this.calenderRepository = calenderRepository;
        this.billRepository = billRepository;
        this.placedRepository = placedRepository;
        this.userRepository = userRepository;
        this.clubRepository = clubRepository;
        this.pitchRepository = pitchRepository;
        this.pitchPriceRepository = pitchPriceRepository;
    }

    public boolean isOrderAlreadyProcessed(Long orderCode) {
        return orderCode != null && billRepository.existsByOrderCode(orderCode);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private BookingService booking;
    @Transactional
    public void generateForPitch(Long pitchId, LocalDate date) {
        var pitch=pitchRepository.lockById(pitchId).orElseThrow(() -> new ResourceNotFoundException("Sân không tồn tại"));
        booking.manage(pitch.getClub());
        if(date.isBefore(BookingService.now().toLocalDate()) || date.isAfter(BookingService.now().toLocalDate().plusDays(90))) throw new BadRequestException("Ngày ngoài phạm vi 90 ngày");
        List<PitchPrice> prices = pitchPriceRepository.findByPitchId(pitchId);
        for (PitchPrice priceConfig : prices) {
            generateSlotsFromPrice(priceConfig, date, 60);
        }
    }

    private void generateSlotsFromPrice(PitchPrice priceConfig, LocalDate date, int slotDurationMinutes) {
        LocalTime current = priceConfig.getTimeStart();
        LocalTime end = priceConfig.getTimeEnd();
        while (current.plusMinutes(slotDurationMinutes).isBefore(end)
                || current.plusMinutes(slotDurationMinutes).equals(end)) {
            LocalDateTime startSlot = date.atTime(current);
            if (!calenderRepository.existsByPitchIdAndStartTime(priceConfig.getPitch().getId(), startSlot)) {
                Calender slot = new Calender();
                slot.setPitch(priceConfig.getPitch());
                slot.setPrice(priceConfig.getPrice());
                slot.setStartTime(startSlot);
                slot.setEndTime(date.atTime(current.plusMinutes(slotDurationMinutes)));
                slot.setActive(true);
                slot.setCreatedBy("SYSTEM_AUTO");
                calenderRepository.save(slot);
            }
            current = current.plusMinutes(slotDurationMinutes);
        }
    }
}
