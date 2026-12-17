import java.util.*;

public class ShortestRoutes {
    public static void main(String[] args) {
        int n = 5;
        int[][] roads = {{0, 1, 4}, {0, 2, 1}, {2, 1, 2}, {1, 3, 5}, {2, 3, 8}, {3, 4, 3}};
        Map<Integer, List<int[]>> near = new HashMap<>();
        for (int i = 0; i < n; i++) {
            near.put(i, new ArrayList<>());
        }
        for (int[] r : roads) {
            near.get(r[0]).add(new int[] {r[1], r[2]});
            near.get(r[1]).add(new int[] {r[0], r[2]});
        }
        int[] best = new int[n];
        Arrays.fill(best, Integer.MAX_VALUE);
        best[0] = 0;
        PriorityQueue<int[]> pq = new PriorityQueue<>((a, b) -> a[1] - b[1]);
        pq.offer(new int[] {0, 0});
        while (!pq.isEmpty()) {
            int[] top = pq.poll();
            int u = top[0];
            if (top[1] > best[u]) {
                continue;
            }
            for (int[] e : near.get(u)) {
                int v = e[0];
                int total = best[u] + e[1];
                if (total < best[v]) {
                    best[v] = total;
                    pq.offer(new int[] {v, total});
                }
            }
        }
        System.out.println(Arrays.toString(best));
    }
}
