class Solution {
    private final Map<String, String> boss = new HashMap<>();

    public int countGroups(List<List<String>> pairs) {
        for (List<String> p : pairs) {
            boss.putIfAbsent(p.get(0), p.get(0));
            boss.putIfAbsent(p.get(1), p.get(1));
            boss.put(find(p.get(0)), find(p.get(1)));
        }
        int groups = 0;
        for (String w : boss.keySet()) if (find(w).equals(w)) groups++;
        return groups;
    }

    private String find(String w) {
        while (!boss.get(w).equals(w)) w = boss.get(w);
        return w;
    }
}
