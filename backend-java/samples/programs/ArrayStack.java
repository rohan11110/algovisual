public class ArrayStack {
    private int[] data = new int[2];
    private int top = 0;

    void push(int x) {
        if (top == data.length) {
            int[] bigger = new int[data.length * 2];
            for (int i = 0; i < data.length; i++) {
                bigger[i] = data[i];
            }
            data = bigger;
        }
        data[top++] = x;
    }

    int pop() {
        if (top == 0) throw new IllegalStateException("empty stack");
        return data[--top];
    }

    boolean isEmpty() {
        return top == 0;
    }

    public static void main(String[] args) {
        ArrayStack s = new ArrayStack();
        for (int i = 1; i <= 5; i++) {
            s.push(i * 10);
        }
        StringBuilder sb = new StringBuilder();
        while (!s.isEmpty()) {
            sb.append(s.pop()).append(' ');
        }
        System.out.println(sb.toString().trim());
    }
}
