public class MinHeap {
    private final int[] heap = new int[16];
    private int size;

    void push(int x) {
        heap[size] = x;
        int i = size++;
        while (i > 0 && heap[(i - 1) / 2] > heap[i]) {
            int p = (i - 1) / 2;
            int t = heap[p];
            heap[p] = heap[i];
            heap[i] = t;
            i = p;
        }
    }

    int pop() {
        int top = heap[0];
        heap[0] = heap[--size];
        int i = 0;
        while (true) {
            int l = 2 * i + 1, r = 2 * i + 2, m = i;
            if (l < size && heap[l] < heap[m]) m = l;
            if (r < size && heap[r] < heap[m]) m = r;
            if (m == i) break;
            int t = heap[m];
            heap[m] = heap[i];
            heap[i] = t;
            i = m;
        }
        return top;
    }

    public static void main(String[] args) {
        MinHeap h = new MinHeap();
        for (int x : new int[] {9, 4, 7, 1, 8, 2}) {
            h.push(x);
        }
        StringBuilder sb = new StringBuilder();
        while (h.size > 0) {
            sb.append(h.pop()).append(' ');
        }
        System.out.println(sb.toString().trim());
    }
}
