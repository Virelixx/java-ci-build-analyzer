package dev.buildtriage.demo;

public final class OrderService {
    public int total(int subtotal, boolean couponApplied) {
        return couponApplied ? subtotal - subtotal / 10 : subtotal;
    }
}
