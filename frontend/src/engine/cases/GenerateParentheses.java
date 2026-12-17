class Solution {
    private final List<String> out = new ArrayList<>();

    public List<String> generateParenthesis(int n) {
        go(new StringBuilder(), n, n);
        return out;
    }

    private void go(StringBuilder sb, int open, int close) {
        if (close == 0) {
            out.add(sb.toString());
            return;
        }
        if (open > 0) {
            sb.append('(');
            go(sb, open - 1, close);
            sb.deleteCharAt(sb.length() - 1);
        }
        if (close > open) {
            sb.append(')');
            go(sb, open, close - 1);
            sb.deleteCharAt(sb.length() - 1);
        }
    }
}
