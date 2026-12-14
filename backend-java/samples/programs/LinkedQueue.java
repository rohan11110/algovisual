public class LinkedQueue<T> {
    private class Node {
        T value;
        Node next;
    }

    private Node head;
    private Node tail;
    private int size;

    void enqueue(T value) {
        Node n = new Node();
        n.value = value;
        if (tail == null) {
            head = tail = n;
        } else {
            tail.next = n;
            tail = n;
        }
        size++;
    }

    T dequeue() {
        T v = head.value;
        head = head.next;
        if (head == null) tail = null;
        size--;
        return v;
    }

    public static void main(String[] args) {
        LinkedQueue<String> q = new LinkedQueue<>();
        q.enqueue("a");
        q.enqueue("b");
        q.enqueue("c");
        System.out.println(q.dequeue() + q.dequeue() + " size=" + q.size);
    }
}
