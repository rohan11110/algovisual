class Solution {
    List<Integer>[] g;
    int[] color;
    public boolean canFinish(int numCourses, int[][] prerequisites) {
        g = new List[numCourses];
        color = new int[numCourses];
        for (int i = 0; i < numCourses; i++) {
            g[i] = new ArrayList<>();
        }
        for (int[] p : prerequisites) {
            g[p[1]].add(p[0]);
        }
        for (int i = 0; i < numCourses; i++) {
            if (color[i] == 0 && cyc(i)) return false;
        }
        return true;
    }
    boolean cyc(int node) {
        color[node] = 1;
        for (int nxt : g[node]) {
            if (color[nxt] == 1) return true;
            if (color[nxt] == 0 && cyc(nxt)) return true;
        }
        color[node] = 2;
        return false;
    }
}
