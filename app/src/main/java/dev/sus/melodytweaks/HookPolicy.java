package dev.sus.melodytweaks;

import java.util.Properties;

final class HookPolicy {
    private HookPolicy() {}
    static boolean enabled(Properties properties, String key) {
        return "true".equals(properties.getProperty(key));
    }
    static int battery(int incoming, int cached) {
        if (incoming >= 0 && incoming <= 100) return incoming;
        return cached >= 0 && cached <= 100 ? cached : -1;
    }
    static boolean coordinates(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon) && lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180;
    }
}
