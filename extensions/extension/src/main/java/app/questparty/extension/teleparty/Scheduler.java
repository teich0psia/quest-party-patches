package app.questparty.extension.teleparty;

/** Runs all party work on one thread. This is the main thread on Android, because the player requires it. */
public interface Scheduler {
    void post(Runnable task);

    void postDelayed(Runnable task, long delayMs);

    /** Removes every pending run of the task. */
    void cancel(Runnable task);
}
