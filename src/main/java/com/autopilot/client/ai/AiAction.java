package com.autopilot.client.ai;

import java.util.Map;

/** LLM 返回的一个动作（函数调用），带安全的参数读取辅助方法。 */
public record AiAction(String name, Map<String, Object> arguments) {
    public double num(String key, double def) {
        Object o = this.arguments == null ? null : this.arguments.get(key);
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        if (o instanceof String s) {
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    public int int_(String key, int def) {
        return (int) Math.round(this.num(key, (double) def));
    }

    public String str(String key, String def) {
        Object o = this.arguments == null ? null : this.arguments.get(key);
        return o == null ? def : String.valueOf(o);
    }

    public boolean bool(String key, boolean def) {
        Object o = this.arguments == null ? null : this.arguments.get(key);
        if (o instanceof Boolean b) {
            return b;
        }
        if (o instanceof String s) {
            return Boolean.parseBoolean(s);
        }
        return def;
    }

    public boolean has(String key) {
        return this.arguments != null && this.arguments.containsKey(key);
    }
}
