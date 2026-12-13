package com.gopitch.GoPitch.domain.response.revenue;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Tổng hợp phân tích doanh thu cho Admin.
 *
 * `owners` là mảng phân tích theo từng chủ sân; `daily` là doanh thu theo
 * ngày để vẽ biểu đồ. `totals` là số liệu toàn hệ thống trong cùng khoảng.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RevenueAnalysisDTO {
    private List<OwnerRevenueDTO> owners;
    /** Doanh thu đã thanh toán theo ngày (yyyy-MM-dd). */
    private Map<String, Double> daily;
    /** Tổng toàn hệ thống trong khoảng ngày. */
    private double total;
    private long paidCount;
    private long count;
    private String from;
    private String to;
}
