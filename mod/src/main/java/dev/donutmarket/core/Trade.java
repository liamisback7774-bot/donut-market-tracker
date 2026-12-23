package dev.donutmarket.core;

/**
 * One completed sale seen in the player's own chat.
 *
 * @param role        "buy" if this player bought, "sell" if this player's listing sold
 * @param approximate true when chat showed a rounded price such as $440K
 */
public record Trade(String reportId, String role, String itemId, long quantity, double total,
                    long soldAt, boolean approximate, String buyer, String seller) {
}
