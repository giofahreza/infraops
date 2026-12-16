package com.termux.terminal;

/**
 * Connects the Termux terminal emulator to a PTY managed outside the Android process.
 */
public interface RemoteTerminalTransport {

    void write(byte[] data, int offset, int count);

    void resize(int columns, int rows, int cellWidthPixels, int cellHeightPixels);

    void close();
}
