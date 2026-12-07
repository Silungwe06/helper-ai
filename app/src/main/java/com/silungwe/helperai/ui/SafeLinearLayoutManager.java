package com.silungwe.helperai.ui;

import android.content.Context;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * LinearLayoutManager that survives the well-known RecyclerView "Inconsistency detected" /
 * "Called attach on a child which is not detached" layout errors (they happen when messages are added
 * quickly while a tall bubble is on screen). On such an error the layout is skipped and the list is
 * rebuilt on the next pass instead of crashing the app.
 */
public class SafeLinearLayoutManager extends LinearLayoutManager {

    public interface Recovery {
        void onLayoutProblem();
    }

    private Recovery recovery;

    public SafeLinearLayoutManager(Context context) {
        super(context);
    }

    public void setRecovery(Recovery recovery) {
        this.recovery = recovery;
    }

    @Override
    public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
        try {
            super.onLayoutChildren(recycler, state);
        } catch (IndexOutOfBoundsException | IllegalArgumentException | IllegalStateException e) {
            if (recovery != null) recovery.onLayoutProblem();
        }
    }

    @Override
    public boolean supportsPredictiveItemAnimations() {
        return false;
    }
}
