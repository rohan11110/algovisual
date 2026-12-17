public class TreeDepth {
    static class TreeNode {
        int val;
        TreeNode left;
        TreeNode right;

        TreeNode(int val) {
            this.val = val;
        }
    }

    static int depth(TreeNode t) {
        if (t == null) {
            return 0;
        }
        int a = depth(t.left);
        int b = depth(t.right);
        return 1 + Math.max(a, b);
    }

    public static void main(String[] args) {
        TreeNode root = new TreeNode(3);
        root.left = new TreeNode(9);
        root.right = new TreeNode(20);
        root.right.left = new TreeNode(15);
        root.right.right = new TreeNode(7);
        System.out.println(depth(root));
    }
}
