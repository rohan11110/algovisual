// int[][] as a table of answers: each cell is filled from cells filled before it.
public class GridPathsDp {
    static int cheapest(int[][] cost) {
        int rows = cost.length, cols = cost[0].length;
        int[][] t = new int[rows][cols];
        for (int i = 0; i < rows; i++) {
            for (int j = 0; j < cols; j++) {
                if (i == 0 && j == 0) {
                    t[i][j] = cost[i][j];
                } else if (i == 0) {
                    t[i][j] = t[i][j - 1] + cost[i][j];
                } else if (j == 0) {
                    t[i][j] = t[i - 1][j] + cost[i][j];
                } else {
                    t[i][j] = Math.min(t[i - 1][j], t[i][j - 1]) + cost[i][j];
                }
            }
        }
        return t[rows - 1][cols - 1];
    }

    public static void main(String[] args) {
        int[][] cost = {{1, 3, 1, 2}, {1, 5, 1, 3}, {4, 2, 1, 1}};
        System.out.println(cheapest(cost));
    }
}
