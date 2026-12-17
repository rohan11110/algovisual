// int[][] as an adjacency matrix: m[i][j] says whether i and j are connected.
public class FriendCircles {
    static int circles(int[][] m) {
        boolean[] seen = new boolean[m.length];
        int groups = 0;
        for (int i = 0; i < m.length; i++) {
            if (!seen[i]) {
                groups++;
                visit(m, i, seen);
            }
        }
        return groups;
    }

    static void visit(int[][] m, int i, boolean[] seen) {
        seen[i] = true;
        for (int j = 0; j < m.length; j++) {
            if (m[i][j] == 1 && !seen[j]) {
                visit(m, j, seen);
            }
        }
    }

    public static void main(String[] args) {
        int[][] m = {{1, 1, 0, 0, 0}, {1, 1, 1, 0, 0}, {0, 1, 1, 0, 0}, {0, 0, 0, 1, 1}, {0, 0, 0, 1, 1}};
        System.out.println(circles(m));
    }
}
