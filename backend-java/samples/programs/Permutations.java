import java.util.ArrayList;
import java.util.List;

public class Permutations {
    static void permute(List<Integer> current, boolean[] used, int[] items, List<List<Integer>> out) {
        if (current.size() == items.length) {
            out.add(new ArrayList<>(current));
            return;
        }
        for (int i = 0; i < items.length; i++) {
            if (used[i]) continue;
            used[i] = true;
            current.add(items[i]);
            permute(current, used, items, out);
            current.remove(current.size() - 1);
            used[i] = false;
        }
    }

    public static void main(String[] args) {
        int[] items = {1, 2, 3};
        List<List<Integer>> out = new ArrayList<>();
        permute(new ArrayList<>(), new boolean[items.length], items, out);
        System.out.println(out);
    }
}
