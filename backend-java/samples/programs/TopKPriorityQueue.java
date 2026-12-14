import java.util.PriorityQueue;

public class TopKPriorityQueue {
    public static void main(String[] args) {
        int[] nums = {3, 1, 5, 12, 2, 11, 7};
        int k = 3;
        PriorityQueue<Integer> heap = new PriorityQueue<>();
        for (int x : nums) {
            heap.offer(x);
            if (heap.size() > k) {
                heap.poll();
            }
        }
        StringBuilder sb = new StringBuilder();
        while (!heap.isEmpty()) {
            sb.append(heap.poll()).append(' ');
        }
        System.out.println(sb.toString().trim());
    }
}
