package com.code.droid.build;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ProjectAdapter extends RecyclerView.Adapter<ProjectAdapter.VH> {
    public interface Listener {
        void onClick(Project p);
        void onLongClick(Project p);
    }

    private final List<Project> items = new ArrayList<>();
    private final Listener listener;
    private final SimpleDateFormat fmt = new SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault());

    public ProjectAdapter(Listener l) {
        this.listener = l;
    }

    public void setItems(List<Project> list) {
        items.clear();
        items.addAll(list);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_project, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Project p = items.get(position);
        h.name.setText(p.name);
        h.date.setText(fmt.format(new Date(p.createdAt)));
        h.status.setText(p.status);
        h.itemView.setOnClickListener(v -> listener.onClick(p));
        h.itemView.setOnLongClickListener(v -> {
            listener.onLongClick(p);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView name, date, status;

        VH(View v) {
            super(v);
            name = v.findViewById(R.id.tv_name);
            date = v.findViewById(R.id.tv_date);
            status = v.findViewById(R.id.tv_status);
        }
    }
}
