package dev.buildtriage.demo;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OrderServiceTest {
    @Test
    void totalWithoutCouponKeepsSubtotal() {
        // The sample-failure profile supplies the wrong value to generate a real CI failure.
        boolean couponApplied = Boolean.getBoolean("demo.fail");
        assertEquals(500, new OrderService().total(500, couponApplied));
    }
}
