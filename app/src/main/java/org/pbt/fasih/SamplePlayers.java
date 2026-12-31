package org.pbt.fasih;

import android.media.MediaPlayer;

/**
 * Lets go of a MediaPlayer that plays a sample from the internet. Its release() waits until the connection that is being
 * opened answers or gives up, which takes many seconds on a bad network; on the main thread the screen froze meanwhile
 * ("Fasih isn't responding"). The player says nothing more from the moment it is handed over.
 */
final class SamplePlayers {
    private SamplePlayers() {
    }

    static void letGo(final MediaPlayer player) {
        if (player == null) {
            return;
        }
        // a message that is on its way to the main thread finds nobody
        player.setOnPreparedListener(null);
        player.setOnCompletionListener(null);
        player.setOnErrorListener(null);
        Thread t = new Thread(() -> {
            try {
                player.release();
            } catch (Throwable ignored) {
            }
        }, "Sample-Release");
        t.setDaemon(true);
        t.start();
    }
}
