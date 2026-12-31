package com.ccr.viewer;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 请求日志：分页 + 按 提供商/模型 过滤 + 点击查看详情（原生控件） */
public class RequestsFragment extends Fragment {

    private ListView list;
    private Spinner providerSp, modelSp;
    private Button prevBtn, nextBtn, refresh, purgeBtn;
    private TextView pageInfo;
    private ReqAdapter adapter;
    private final List<JSONObject> rows = new ArrayList<>();

    private int page = 1;
    private int totalPages = 1;
    private static final int PAGE_SIZE = 25;
    private boolean optionsLoaded = false;
    /** 最近一次加载所用的筛选条件；用于忽略 setAdapter 后 Spinner 的自动回调（避免重复拉取） */
    private String lastProv, lastMod;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_requests, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        list = v.findViewById(R.id.reqList);
        providerSp = v.findViewById(R.id.providerSpinner);
        modelSp = v.findViewById(R.id.modelSpinner);
        prevBtn = v.findViewById(R.id.prevButton);
        nextBtn = v.findViewById(R.id.nextButton);
        refresh = v.findViewById(R.id.refreshButton);
        purgeBtn = v.findViewById(R.id.purgeButton);
        pageInfo = v.findViewById(R.id.pageInfo);
        adapter = new ReqAdapter();
        list.setAdapter(adapter);
        providerSp.setPopupBackgroundResource(R.drawable.bg_popup);
        modelSp.setPopupBackgroundResource(R.drawable.bg_popup);

        refresh.setOnClickListener(x -> load());
        purgeBtn.setOnClickListener(x -> confirmPurge());
        prevBtn.setOnClickListener(x -> { if (page > 1) { page--; load(); } });
        nextBtn.setOnClickListener(x -> { if (page < totalPages) { page++; load(); } });
        providerSp.setOnItemSelectedListener(new SimpleSelect(0));
        modelSp.setOnItemSelectedListener(new SimpleSelect(1));
        list.setOnItemClickListener((parent, view, pos, id) -> showDetail(rows.get(pos)));

        load();
    }

    /** Spinner 选择时触发，忽略首次初始化的自动回调 */
    private class SimpleSelect implements AdapterView.OnItemSelectedListener {
        private final int which;
        SimpleSelect(int which) { this.which = which; }
        @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
            if (!optionsLoaded) return;
            // populateOptions 里 setAdapter 会让 Spinner 自动回调一次（选中第 0 项），
            // 筛选条件实际没变时忽略，避免每次进页面重复请求两遍
            String prov = selectedText(providerSp);
            String mod = selectedText(modelSp);
            if (Objects.equals(prov, lastProv) && Objects.equals(mod, lastMod)) return;
            page = 1;
            load();
        }
        @Override public void onNothingSelected(AdapterView<?> p) { }
    }

    private void load() {
        refresh.setEnabled(false);
        JSONObject filter = new JSONObject();
        try {
            filter.put("page", page);
            filter.put("pageSize", PAGE_SIZE);
            String prov = selectedText(providerSp);
            String mod = selectedText(modelSp);
            lastProv = prov;
            lastMod = mod;
            if (prov != null) filter.put("provider", prov);
            if (mod != null) filter.put("model", mod);
        } catch (Exception ignore) { }

        CcrApi.rpc("getRequestLogs", new JSONArray().put(filter), (ok, value, error) -> {
            if (!isAdded()) return;
            refresh.setEnabled(true);
            if (!ok || !(value instanceof JSONObject)) {
                pageInfo.setText("加载失败：" + (error != null ? error : "返回数据格式异常"));
                return;
            }
            JSONObject o = (JSONObject) value;
            totalPages = Math.max(1, o.optInt("totalPages", 1));
            page = o.optInt("page", page);
            rows.clear();
            JSONArray items = o.optJSONArray("items");
            if (items != null) for (int i = 0; i < items.length(); i++) rows.add(items.optJSONObject(i));
            adapter.notifyDataSetChanged();
            pageInfo.setText("第 " + page + " / " + totalPages + " 页（共 " + o.optInt("total", 0) + " 条）");
            prevBtn.setEnabled(page > 1);
            nextBtn.setEnabled(page < totalPages);
            if (!optionsLoaded) populateOptions(o.optJSONObject("options"));
        });
    }

    private void populateOptions(JSONObject options) {
        if (options == null) return;
        JSONArray provs = options.optJSONArray("providers");
        JSONArray mods = options.optJSONArray("models");
        List<String> p = new ArrayList<>(); p.add("全部");
        List<String> m = new ArrayList<>(); m.add("全部");
        if (provs != null) for (int i = 0; i < provs.length(); i++) p.add(provs.optString(i));
        if (mods != null) for (int i = 0; i < mods.length(); i++) m.add(mods.optString(i));
        providerSp.setAdapter(new ArrayAdapter<>(requireContext(),
                R.layout.item_spinner, p));
        modelSp.setAdapter(new ArrayAdapter<>(requireContext(),
                R.layout.item_spinner, m));
        ((ArrayAdapter<?>) providerSp.getAdapter()).setDropDownViewResource(R.layout.item_spinner_dropdown);
        ((ArrayAdapter<?>) modelSp.getAdapter()).setDropDownViewResource(R.layout.item_spinner_dropdown);
        optionsLoaded = true;
    }

    private String selectedText(Spinner sp) {
        Object o = sp.getSelectedItem();
        if (o == null) return null;
        String s = o.toString();
        return "全部".equals(s) || s.isEmpty() ? null : s;
    }

    /* ---------------- 清理日志 ---------------- */

    /**
     * 清理：先跑一次 dry-run 把将删除的条数/文件数/字节数给用户看，确认后再真删。
     * 服务端 purgeRequestLogs 删除 3 天前的请求日志、关联原始 trace 和已无人引用的
     * 日志体文件；用量记录（usage-linked）不动。
     */
    private void confirmPurge() {
        new AlertDialog.Builder(requireContext(), R.style.Theme_CCRViewer_Dialog)
                .setTitle("清理日志数据")
                .setMessage("将删除 3 天前的请求日志、关联的原始 trace 与无人引用的日志体文件（用量记录不受影响）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("继续", (d, w) -> purge(true))
                .show();
    }

    private void purge(boolean dryRun) {
        purgeBtn.setEnabled(false);
        JSONObject arg = new JSONObject();
        try { arg.put("dryRun", dryRun); } catch (Exception ignore) { }
        CcrApi.rpc("purgeRequestLogs", new JSONArray().put(arg), (ok, value, error) -> {
            if (!isAdded()) return;
            purgeBtn.setEnabled(true);
            if (!ok || !(value instanceof JSONObject)) {
                toast("清理失败：" + (error != null ? error : "返回数据格式异常"));
                return;
            }
            JSONObject o = (JSONObject) value;
            String summary = "日志 " + o.optLong("deletedRows", 0) + " 条 · 文件 "
                    + o.optLong("deletedFiles", 0) + " 个 · 释放 "
                    + humanBytes(o.optLong("freedBytes", 0))
                    + (o.optInt("rawTraces", 0) > 0 ? " · trace " + o.optInt("rawTraces", 0) + " 条" : "");
            if (dryRun) {
                new AlertDialog.Builder(requireContext(), R.style.Theme_CCRViewer_Dialog)
                        .setTitle("确认清理")
                        .setMessage(summary + "\n\n确定删除？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清理", (d, w) -> purge(false))
                        .show();
            } else {
                toast("已清理：" + summary);
                page = 1;
                load();
            }
        });
    }

    private static String humanBytes(long n) {
        if (n >= 1L << 30) return String.format("%.2f GB", n / (double) (1L << 30));
        if (n >= 1L << 20) return String.format("%.2f MB", n / (double) (1L << 20));
        if (n >= 1L << 10) return String.format("%.1f KB", n / (double) (1L << 10));
        return n + " B";
    }

    private void toast(String s) {
        Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }

    private void showDetail(JSONObject r) {
        long id = r.optLong("id", 0);
        // 网关的 getRequestLogDetail 期望 {"id": ...}（对象），传裸 id 会返回 null
        JSONObject idArg = new JSONObject();
        try { idArg.put("id", id); } catch (Exception ignore) { }
        CcrApi.rpc("getRequestLogDetail", new JSONArray().put(idArg), (ok, value, error) -> {
            if (!isAdded()) return;
            String body;
            if (ok && value instanceof JSONObject) {
                JSONObject v = (JSONObject) value;
                StringBuilder sb = new StringBuilder();
                sb.append("状态 ").append(v.optInt("statusCode", 0))
                        .append(" · ").append(v.optBoolean("ok", false) ? "成功" : "失败")
                        .append(" · ").append(v.optLong("durationMs", 0)).append("ms\n\n");
                for (String key : new String[]{"requestBody", "responseBody"}) {
                    JSONObject b = v.optJSONObject(key);
                    if (b == null) continue;
                    String text = b.optString("text", "");
                    if (text.length() > 20000) text = text.substring(0, 20000) + "…（截断）";
                    sb.append("── ").append(key).append(" ").append(b.optLong("sizeBytes", 0))
                            .append(" bytes ──\n").append(text).append("\n\n");
                }
                if (sb.length() == 0) { try { sb.append(v.toString(2)); } catch (Exception ignore) { } }
                body = sb.toString();
            } else {
                body = "加载失败：" + error;
            }
            new AlertDialog.Builder(requireContext(), R.style.Theme_CCRViewer_Dialog)
                    .setTitle("请求 #" + id)
                    .setMessage(body)
                    .setPositiveButton("关闭", null)
                    .show();
        });
    }

    private class ReqAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            if (convert == null) {
                convert = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_request, parent, false);
            }
            JSONObject r = rows.get(i);
            boolean ok = r.optBoolean("ok", false);
            TextView badge = convert.findViewById(R.id.reqBadge);
            badge.setText(ok ? "成功" : "失败");
            badge.setTextColor(ok ? 0xFF2DD4BF : 0xFFF87171);
            ((TextView) convert.findViewById(R.id.reqTime)).setText(Ui.time(r.optString("createdAt", "")));
            ((TextView) convert.findViewById(R.id.reqDur)).setText(Ui.ms(r.optLong("durationMs", 0)));
            ((TextView) convert.findViewById(R.id.reqLine1)).setText(
                    r.optString("model", "") + "  @" + r.optString("provider", ""));
            ((TextView) convert.findViewById(R.id.reqLine2)).setText(
                    "入 " + Ui.tok(r.optLong("inputTokens", 0))
                            + " · 出 " + Ui.tok(r.optLong("outputTokens", 0))
                            + " · 缓存 " + Ui.tok(r.optLong("cacheReadTokens", 0))
                            + " · 状态 " + r.optInt("statusCode", 0)
                            + " · " + r.optString("method", "")
                            + " " + r.optString("path", ""));
            return convert;
        }
    }
}
