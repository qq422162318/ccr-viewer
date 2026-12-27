package com.ccr.viewer;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

/**
 * 主界面：登录门 + 底部标签导航。
 *
 * 原生实现（无 WebView）：登录成功后直接通过 CcrApi 的 RPC 接口拉数据、
 * 用原生控件绘制 概览/用量/请求/配置 四个页面。
 *
 * 四个页签用 hide/show 缓存而非 replace 重建：切换页签不丢页面状态
 * （请求页的分页/筛选、配置页未保存的修改），也不重复发起网络请求。
 */
public class MainActivity extends AppCompatActivity {

    private static final String PREFS = "ccr";
    private static final String KEY_TOKEN = "token";
    private static final String TAG_LOGIN = "tab_login";
    private static final int TAB_COUNT = 4;

    private SharedPreferences prefs;
    private View bottomBar;
    private TextView tabOverview, tabUsage, tabRequests, tabConfig;

    /** 页签缓存；进程被杀重建后由 FragmentManager 重新关联 */
    private final Fragment[] tabs = new Fragment[TAB_COUNT];
    private int currentTab = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // CrashLog 已移到 CcrApp（Application）初始化，覆盖更早的崩溃
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        bottomBar = findViewById(R.id.bottomBar);
        tabOverview = findViewById(R.id.tab_overview);
        tabUsage = findViewById(R.id.tab_usage);
        tabRequests = findViewById(R.id.tab_requests);
        tabConfig = findViewById(R.id.tab_config);

        tabOverview.setOnClickListener(v -> selectTab(0));
        tabUsage.setOnClickListener(v -> selectTab(1));
        tabRequests.setOnClickListener(v -> selectTab(2));
        tabConfig.setOnClickListener(v -> selectTab(3));

        // 进程重建：FragmentManager 已恢复页签 Fragment，重新关联缓存数组
        FragmentManager fm = getSupportFragmentManager();
        for (int i = 0; i < TAB_COUNT; i++) {
            tabs[i] = fm.findFragmentByTag("tab_" + i);
            if (tabs[i] != null && !tabs[i].isHidden()) currentTab = i;
        }

        String saved = prefs.getString(KEY_TOKEN, "");
        if (saved.isEmpty()) {
            showLogin(null);
        } else {
            CcrApi.setToken(saved);
            tryAuthAndEnter();
        }
    }

    /** 用已保存的令牌自动登录，失败则落到登录页 */
    private void tryAuthAndEnter() {
        CcrApi.auth(CcrApi.getToken(), (ok, value, error) -> {
            // 回调到达时 Activity 可能已销毁/进入后台保存状态之后
            if (isFinishing() || isDestroyed()) return;
            if (ok) showTabs();
            else showLogin(error);
        });
    }

    /** 显示登录页（隐藏底部栏与所有已缓存的页签） */
    public void showLogin(String error) {
        if (isFinishing() || isDestroyed()) return;
        bottomBar.setVisibility(View.GONE);
        FragmentManager fm = getSupportFragmentManager();
        FragmentTransaction ft = fm.beginTransaction();
        for (Fragment f : tabs) if (f != null) ft.hide(f);
        // 重建登录页以携带最新的错误信息
        Fragment login = fm.findFragmentByTag(TAG_LOGIN);
        if (login != null) ft.remove(login);
        ft.add(R.id.container, LoginFragment.newInstance(error), TAG_LOGIN);
        // 异步回调可能落在 onSaveInstanceState 之后，用 AllowingStateLoss 避免崩溃
        ft.commitAllowingStateLoss();
    }

    /** 登录成功回调（LoginFragment 调用） */
    public void onLoginSuccess(String token) {
        prefs.edit().putString(KEY_TOKEN, token).apply();
        CcrApi.setToken(token);
        showTabs();
    }

    /** 退出登录：清除令牌与页面缓存，回到登录页 */
    public void logout() {
        prefs.edit().remove(KEY_TOKEN).apply();
        CcrApi.setToken("");
        FragmentManager fm = getSupportFragmentManager();
        FragmentTransaction ft = fm.beginTransaction();
        for (int i = 0; i < TAB_COUNT; i++) {
            if (tabs[i] != null) {
                ft.remove(tabs[i]);
                tabs[i] = null;
            }
        }
        currentTab = -1;
        ft.commitAllowingStateLoss();
        showLogin(null);
    }

    private void showTabs() {
        if (isFinishing() || isDestroyed()) return;
        bottomBar.setVisibility(View.VISIBLE);
        FragmentManager fm = getSupportFragmentManager();
        Fragment login = fm.findFragmentByTag(TAG_LOGIN);
        if (login != null) {
            fm.beginTransaction().remove(login).commitAllowingStateLoss();
        }
        // 进程重建恢复时回到之前停留的页签
        selectTab(currentTab >= 0 ? currentTab : 0);
    }

    private void selectTab(int index) {
        FragmentManager fm = getSupportFragmentManager();
        FragmentTransaction ft = fm.beginTransaction();
        if (currentTab >= 0 && currentTab != index && tabs[currentTab] != null) {
            ft.hide(tabs[currentTab]);
        }
        if (tabs[index] == null) {
            tabs[index] = createTab(index);
            ft.add(R.id.container, tabs[index], "tab_" + index);
        } else {
            ft.show(tabs[index]);
        }
        currentTab = index;
        ft.commitAllowingStateLoss();
        styleTab(tabOverview, index == 0);
        styleTab(tabUsage, index == 1);
        styleTab(tabRequests, index == 2);
        styleTab(tabConfig, index == 3);
    }

    private Fragment createTab(int index) {
        switch (index) {
            case 0: return new OverviewFragment();
            case 1: return new UsageFragment();
            case 2: return new RequestsFragment();
            default: return new ConfigFragment();
        }
    }

    private void styleTab(TextView tv, boolean selected) {
        tv.setTextColor(selected ? 0xFF5EEAD4 : 0xFF71839A);
        tv.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        tv.setSelected(selected);
    }
}