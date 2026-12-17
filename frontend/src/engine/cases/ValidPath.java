class Solution {
    public boolean validPath(int n, int[][] edges, int source, int destination) {
        Map<Integer, List<Integer>> graph = new HashMap<>();
        for (int[] e : edges) {
            graph.computeIfAbsent(e[0], k -> new ArrayList<>()).add(e[1]);
            graph.computeIfAbsent(e[1], k -> new ArrayList<>()).add(e[0]);
        }
        boolean[] seen = new boolean[n];
        Stack<Integer> stack = new Stack<>();
        stack.push(source);
        while (!stack.isEmpty()) {
            int node = stack.pop();
            if (node == destination) return true;
            if (seen[node]) continue;
            seen[node] = true;
            for (int next : graph.get(node)) {
                if (!seen[next]) stack.push(next);
            }
        }
        return false;
    }
}
