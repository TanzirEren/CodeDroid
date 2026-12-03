package com.code.droid.build;

import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;

public class ThemeAdapter extends RecyclerView.Adapter<ThemeAdapter.VH> {
    public interface Listener {
        void onPick(int index);
    }

    private int selected;
    private final Listener listener;

    public ThemeAdapter(int selected, Listener l) {
        this.selected = selected;
        this.listener = l;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_theme, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        h.name.setText(ThemeManager.NAMES[position]);
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(ThemeManager.SWATCH[position]);
        h.swatch.setBackground(gd);
        boolean sel = position == selected;
        h.check.setVisibility(sel ? View.VISIBLE : View.INVISIBLE);
        h.card.setStrokeWidth(sel ? (int) (2 * h.card.getResources().getDisplayMetrics().density) : 0);
        h.card.setStrokeColor(ThemeManager.SWATCH[position]);
        h.card.setOnClickListener(v -> {
            selected = position;
            listener.onPick(position);
        });
    }

    @Override
    public int getItemCount() {
        return ThemeManager.NAMES.length;
    }

    static class VH extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final View swatch;
        final TextView name;
        final ImageView check;

        VH(View v) {
            super(v);
            card = (MaterialCardView) v;
            swatch = v.findViewById(R.id.swatch);
            name = v.findViewById(R.id.tv_theme);
            check = v.findViewById(R.id.iv_check);
        }
    }
}
