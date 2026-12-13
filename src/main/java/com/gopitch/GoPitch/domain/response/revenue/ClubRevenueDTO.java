package com.gopitch.GoPitch.domain.response.revenue;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Doanh thu của một CLB trong khoảng ngày. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ClubRevenueDTO {
    private long clubId;
    private String clubName;
    private double total;
    private long count;
    private long paidCount;
}
