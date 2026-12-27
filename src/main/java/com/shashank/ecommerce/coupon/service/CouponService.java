package com.shashank.ecommerce.coupon.service;

import com.shashank.ecommerce.coupon.dto.request.ApplyCouponRequest;
import com.shashank.ecommerce.coupon.dto.request.CreateCouponRequest;
import com.shashank.ecommerce.coupon.dto.request.UpdateCouponRequest;
import com.shashank.ecommerce.coupon.dto.response.CouponApplyResponse;
import com.shashank.ecommerce.coupon.dto.response.CouponResponse;

import java.util.List;

public interface CouponService {

    CouponResponse createCoupon(CreateCouponRequest request);

    CouponResponse updateCoupon(
            Long id,
            UpdateCouponRequest request
    );

    CouponResponse getCoupon(Long id);

    List<CouponResponse> getAllCoupons();

    void deactivateCoupon(Long id);

    /** Only shows the discount. The coupon is not used yet. */
    CouponApplyResponse applyCoupon(
            ApplyCouponRequest request
    );

    /** Counts one use for a new order. Lock the stock before calling this. */
    CouponApplyResponse useCoupon(
            ApplyCouponRequest request
    );

    /** Gives the use of a cancelled order back. Lock the order and stock before calling this. */
    void releaseCoupon(String code);
}