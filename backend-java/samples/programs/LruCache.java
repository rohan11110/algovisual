import java.util.LinkedHashMap;
import java.util.Map;

// A user class that inherits its storage from a JDK collection.
public class LruCache {
    static class Cache extends LinkedHashMap<Integer, Integer> {
        private final int limit;

        Cache(int limit) {
            super(16, 0.75f, true);
            this.limit = limit;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Integer> eldest) {
            return size() > limit;
        }
    }

    public static void main(String[] args) {
        Cache c = new Cache(2);
        c.put(1, 10);
        c.put(2, 20);
        System.out.println(c.get(1));
        c.put(3, 30);
        System.out.println(c.containsKey(2) + " " + c);
    }
}
