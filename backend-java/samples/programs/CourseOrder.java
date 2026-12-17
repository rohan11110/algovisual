import java.util.*;

// int[][] as a list of edges, turned into adjacency lists.
public class CourseOrder {
    static List<Integer> order(int n, int[][] pairs) {
        List<List<Integer>> next = new ArrayList<>();
        int[] waiting = new int[n];
        for (int i = 0; i < n; i++) {
            next.add(new ArrayList<>());
        }
        for (int[] p : pairs) {
            next.get(p[1]).add(p[0]);
            waiting[p[0]]++;
        }
        Queue<Integer> ready = new LinkedList<>();
        for (int i = 0; i < n; i++) {
            if (waiting[i] == 0) {
                ready.offer(i);
            }
        }
        List<Integer> out = new ArrayList<>();
        while (!ready.isEmpty()) {
            int u = ready.poll();
            out.add(u);
            for (int v : next.get(u)) {
                waiting[v]--;
                if (waiting[v] == 0) {
                    ready.offer(v);
                }
            }
        }
        return out;
    }

    public static void main(String[] args) {
        int[][] pairs = {{1, 0}, {2, 0}, {3, 1}, {3, 2}, {4, 3}};
        System.out.println(order(5, pairs));
    }
}
