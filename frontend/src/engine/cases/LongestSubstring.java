class Solution {
    public int lengthOfLongestSubstring(String s) {
        Map<Character, Integer> last = new HashMap<>();
        int best = 0, left = 0;
        for (int r = 0; r < s.length(); r++) {
            char c = s.charAt(r);
            if (last.containsKey(c)) left = Math.max(left, last.get(c) + 1);
            last.put(c, r);
            best = Math.max(best, r - left + 1);
        }
        return best;
    }
}
