package com.gopitch.GoPitch.domain.response.revenue;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Doanh thu gom theo từng chủ sân (owner) trong một khoảng ngày.
 *
 * Dùng cho màn "Phân tích doanh thu" của Admin: chủ sân là đơn vị kinh doanh
 * được phân tích, không phải CLB — một chủ có thể sở hữu nhiều CLB.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OwnerRevenueDTO {
    private long ownerId;
    private String ownerName;
    private String ownerEmail;
    private long clubCount;
    /** Tổng tiền của các hóa đơn đã thanh toán (VND). */
    private double total;
    /** Tổng số hóa đơn trong khoảng ngày (kể cả chưa thanh toán). */
    private long count;
    /** Số hóa đơn đã thanh toán. */
    private long paidCount;
    /** Doanh thu theo từng CLB của chủ. */
    private List<ClubRevenueDTO> clubs;
}
