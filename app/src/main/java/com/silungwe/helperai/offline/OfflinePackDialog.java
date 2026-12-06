package com.silungwe.helperai.offline;

import android.app.Activity;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.silungwe.helperai.R;

/** Dialog to download, import (sideload) or remove the offline speech pack. */
public class OfflinePackDialog {

    private final Activity activity;
    private final Runnable onChanged;
    private final Runnable requestImport;
    private final OfflinePackManager manager;

    private TextView status;
    private TextView detail;
    private ProgressBar bar;
    private TextView btnDownload;
    private TextView btnImport;
    private TextView btnCancel;
    private TextView btnDelete;

    public OfflinePackDialog(Activity activity, Runnable onChanged, Runnable requestImport) {
        this.activity = activity;
        this.onChanged = onChanged;
        this.requestImport = requestImport;
        this.manager = OfflinePackManager.get(activity);
    }

    public void show() {
        View v = activity.getLayoutInflater().inflate(R.layout.dialog_offline_pack, null);
        status = v.findViewById(R.id.packStatus);
        detail = v.findViewById(R.id.packDetail);
        bar = v.findViewById(R.id.packProgress);
        btnDownload = v.findViewById(R.id.packDownload);
        btnImport = v.findViewById(R.id.packImport);
        btnCancel = v.findViewById(R.id.packCancel);
        btnDelete = v.findViewById(R.id.packDelete);

        btnDownload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                manager.startDownload();
            }
        });
        btnImport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                requestImport.run();
            }
        });
        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                manager.cancel();
            }
        });
        btnDelete.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                manager.delete();
            }
        });

        final AlertDialog dialog = new AlertDialog.Builder(activity, R.style.HelperDialog)
                .setTitle(R.string.pack_title)
                .setView(v)
                .setPositiveButton(R.string.close, null)
                .create();
        manager.setListener(new OfflinePackManager.Listener() {
            @Override
            public void onChanged() {
                refresh();
            }
        });
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                manager.setListener(null);
            }
        });
        dialog.show();
        refresh();
    }

    private void refresh() {
        OfflinePackManager.Phase phase = manager.getPhase();
        boolean installed = manager.isInstalled();
        long partial = manager.partialBytes();

        bar.setVisibility(View.GONE);
        btnCancel.setVisibility(View.GONE);
        btnDownload.setVisibility(View.GONE);
        btnImport.setVisibility(View.GONE);
        btnDelete.setVisibility(View.GONE);
        detail.setText(manager.getMessage());

        if (phase == OfflinePackManager.Phase.DOWNLOADING) {
            status.setText(R.string.pack_downloading);
            bar.setVisibility(View.VISIBLE);
            long total = manager.getTotal();
            if (total > 0) {
                bar.setIndeterminate(false);
                bar.setMax(1000);
                bar.setProgress((int) (manager.getDone() * 1000 / total));
                detail.setText(OfflinePackManager.mb(manager.getDone()) + " / " + OfflinePackManager.mb(total));
            } else {
                bar.setIndeterminate(true);
            }
            btnCancel.setVisibility(View.VISIBLE);
        } else if (phase == OfflinePackManager.Phase.INSTALLING) {
            status.setText(R.string.pack_installing);
            bar.setVisibility(View.VISIBLE);
            bar.setIndeterminate(true);
        } else {
            if (installed) {
                status.setText(R.string.pack_installed);
                btnDelete.setVisibility(View.VISIBLE);
                btnImport.setVisibility(View.VISIBLE);
            } else {
                status.setText(phase == OfflinePackManager.Phase.ERROR ? R.string.pack_error : R.string.pack_missing);
                btnDownload.setVisibility(View.VISIBLE);
                btnImport.setVisibility(View.VISIBLE);
                if (partial > 0) {
                    btnDownload.setText(R.string.pack_resume);
                    if (detail.getText().length() == 0) {
                        detail.setText("Partial download: " + OfflinePackManager.mb(partial));
                    }
                } else {
                    btnDownload.setText(R.string.pack_download);
                    if (detail.getText().length() == 0) {
                        detail.setText(activity.getString(R.string.pack_hint,
                                OfflinePackManager.mb(OfflinePackManager.APPROX_BYTES)));
                    }
                }
            }
            if (phase == OfflinePackManager.Phase.IDLE || phase == OfflinePackManager.Phase.ERROR) {
                onChanged.run();
            }
        }
    }
}
