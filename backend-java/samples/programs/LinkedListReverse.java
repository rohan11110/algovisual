public class LinkedListReverse {
    static class Node {
        int val;
        Node next;

        Node(int val) {
            this.val = val;
        }
    }

    static Node reverse(Node head) {
        Node prev = null;
        Node cur = head;
        while (cur != null) {
            Node next = cur.next;
            cur.next = prev;
            prev = cur;
            cur = next;
        }
        return prev;
    }

    public static void main(String[] args) {
        Node head = new Node(1);
        Node tail = head;
        for (int i = 2; i <= 5; i++) {
            tail.next = new Node(i);
            tail = tail.next;
        }
        head = reverse(head);
        for (Node n = head; n != null; n = n.next) {
            System.out.print(n.val + " ");
        }
        System.out.println();
    }
}
