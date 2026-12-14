public class TrieWords {
    static class TrieNode {
        TrieNode[] children = new TrieNode[26];
        boolean end;
    }

    static void insert(TrieNode root, String word) {
        TrieNode cur = root;
        for (char c : word.toCharArray()) {
            int idx = c - 'a';
            if (cur.children[idx] == null) {
                cur.children[idx] = new TrieNode();
            }
            cur = cur.children[idx];
        }
        cur.end = true;
    }

    static boolean contains(TrieNode root, String word) {
        TrieNode cur = root;
        for (int i = 0; i < word.length(); i++) {
            cur = cur.children[word.charAt(i) - 'a'];
            if (cur == null) return false;
        }
        return cur.end;
    }

    public static void main(String[] args) {
        TrieNode root = new TrieNode();
        insert(root, "cat");
        insert(root, "car");
        insert(root, "dog");
        System.out.println(contains(root, "car") + " " + contains(root, "ca") + " " + contains(root, "dog"));
    }
}
