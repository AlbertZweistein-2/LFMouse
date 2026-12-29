package io.github.albertzweistein2.lfmouse;

/** Way to the computer: cable (Link) or Bluetooth. Buttons: 0 left, 1 right, 2 middle; key = USB HID code. */
interface Out {
    void move(double dx, double dy);
    void button(int b, boolean down);
    void wheel(int n);
    void key(int usage, boolean down);
    boolean connected();
    int state(); // text resource
    void close();
}
