package customlinkedsetV3;

class Node<E> {
    final int hash;
    final E element;
    Node<E> next;
    Node<E> before;
    Node<E> after;

    public Node(int hash, E element, Node<E> next) {
        this.hash = hash;
        this.element = element;
        this.next = next;
    }
}