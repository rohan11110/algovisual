public class GraphDfsRecursive {
    static int[][] graph = {
        {1, 2},
        {3},
        {3},
        {}
    };
    static boolean[] seen = new boolean[4];

    static void dfs(int u) {
        seen[u] = true;
        System.out.print(u + " ");
        for (int v : graph[u]) {
            if (!seen[v]) {
                dfs(v);
            }
        }
    }

    public static void main(String[] args) {
        dfs(0);
        System.out.println();
    }
}
