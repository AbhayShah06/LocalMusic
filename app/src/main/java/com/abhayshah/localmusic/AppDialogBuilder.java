package com.abhayshah.localmusic;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * LocalMusic's own dialog: a dark bottom sheet that matches the album and song sheets.
 * It keeps the small slice of the system AlertDialog.Builder API the app already uses,
 * but never shows the stock gray system dialog.
 */
final class AppDialogBuilder {
    private static final int SURFACE = 0xff17191b, TEXT = 0xfff6f1e8, MUTED = 0xffa8aaa7, ACCENT = 0xffff805f, HANDLE = 0xff636767;
    private static final List<WeakReference<AppDialog>> dialogs = new ArrayList<>();

    private final Context context;
    private CharSequence title, message, positiveText, negativeText, neutralText;
    private View view;
    private CharSequence[] items;
    private int checkedItem = -1;
    private boolean singleChoice, cancelable = true;
    private DialogInterface.OnClickListener itemListener, positiveListener, negativeListener, neutralListener;

    AppDialogBuilder(Context context) { this.context = context; }

    AppDialogBuilder setTitle(CharSequence title) { this.title = title; return this; }
    AppDialogBuilder setMessage(CharSequence message) { this.message = message; return this; }
    AppDialogBuilder setView(View view) { this.view = view; return this; }
    AppDialogBuilder setCancelable(boolean cancelable) { this.cancelable = cancelable; return this; }
    AppDialogBuilder setItems(CharSequence[] items, DialogInterface.OnClickListener listener) { this.items = items; itemListener = listener; singleChoice = false; return this; }
    AppDialogBuilder setSingleChoiceItems(CharSequence[] items, int checked, DialogInterface.OnClickListener listener) { this.items = items; checkedItem = checked; itemListener = listener; singleChoice = true; return this; }
    AppDialogBuilder setPositiveButton(CharSequence text, DialogInterface.OnClickListener listener) { positiveText = text; positiveListener = listener; return this; }
    AppDialogBuilder setNegativeButton(CharSequence text, DialogInterface.OnClickListener listener) { negativeText = text; negativeListener = listener; return this; }
    AppDialogBuilder setNeutralButton(CharSequence text, DialogInterface.OnClickListener listener) { neutralText = text; neutralListener = listener; return this; }

    AppDialog show() { AppDialog dialog = create(); dialog.show(); return dialog; }

    AppDialog create() {
        AppDialog dialog = new AppDialog(context);
        dialogs.removeIf(ref -> { AppDialog existing = ref.get(); return existing == null || !existing.isShowing(); });
        dialogs.add(new WeakReference<>(dialog));

        LinearLayout sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(12), dp(20), dp(12));
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(SURFACE);
        surface.setCornerRadii(new float[]{dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
        sheet.setBackground(surface);

        View handle = new View(context);
        GradientDrawable handleShape = new GradientDrawable();
        handleShape.setColor(HANDLE);
        handleShape.setCornerRadius(dp(2));
        handle.setBackground(handleShape);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(34), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(16);
        sheet.addView(handle, handleParams);

        if (title != null && title.length() > 0) {
            TextView heading = text(title, 20, TEXT, true);
            heading.setPadding(0, 0, 0, dp(message == null && view == null && items != null ? 6 : 10));
            sheet.addView(heading);
        }
        if (message != null && message.length() > 0) {
            TextView body = text(message, 15, MUTED, false);
            body.setLineSpacing(0, 1.15f);
            body.setPadding(0, 0, 0, dp(12));
            sheet.addView(body);
        }

        if (view != null) {
            if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
            Capped cap = new Capped(context, .72f);
            if (view instanceof ScrollView || view instanceof android.widget.AbsListView) cap.addView(view, new FrameLayout.LayoutParams(-1, -2));
            else {
                ScrollView scroll = new ScrollView(context);
                scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
                scroll.addView(view, new FrameLayout.LayoutParams(-1, -2));
                cap.addView(scroll, new FrameLayout.LayoutParams(-1, -2));
            }
            sheet.addView(cap, new LinearLayout.LayoutParams(-1, -2));
        }

        if (items != null) {
            LinearLayout list = new LinearLayout(context);
            list.setOrientation(LinearLayout.VERTICAL);
            for (int i = 0; i < items.length; i++) list.addView(itemRow(dialog, list, i), new LinearLayout.LayoutParams(-1, dp(52)));
            Capped cap = new Capped(context, .62f);
            ScrollView scroll = new ScrollView(context);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.addView(list, new FrameLayout.LayoutParams(-1, -2));
            cap.addView(scroll, new FrameLayout.LayoutParams(-1, -2));
            sheet.addView(cap, new LinearLayout.LayoutParams(-1, -2));
        }

        if (positiveText != null || negativeText != null || neutralText != null) {
            LinearLayout buttons = new LinearLayout(context);
            buttons.setGravity(Gravity.CENTER_VERTICAL);
            buttons.setPadding(0, dp(8), 0, 0);
            if (neutralText != null) buttons.addView(button(dialog, neutralText, DialogInterface.BUTTON_NEUTRAL, neutralListener, MUTED));
            View spacer = new View(context);
            buttons.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
            if (negativeText != null) buttons.addView(button(dialog, negativeText, DialogInterface.BUTTON_NEGATIVE, negativeListener, TEXT));
            if (positiveText != null) buttons.addView(button(dialog, positiveText, DialogInterface.BUTTON_POSITIVE, positiveListener, ACCENT));
            sheet.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        }

        Guard guard = new Guard(context);
        guard.addView(sheet, new FrameLayout.LayoutParams(-1, -2));
        dialog.setContentView(guard);
        dialog.setCancelable(cancelable);
        dialog.setCanceledOnTouchOutside(cancelable);
        return dialog;
    }

    private View itemRow(AppDialog dialog, LinearLayout list, int index) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setClickable(true);
        TypedValue ripple = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) row.setBackgroundResource(ripple.resourceId);
        boolean checked = singleChoice && index == checkedItem;
        TextView label = text(items[index], 16, checked ? ACCENT : TEXT, checked);
        label.setSingleLine(false);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        if (singleChoice) {
            TextView mark = text(checked ? "✓" : "", 16, ACCENT, true);
            mark.setGravity(Gravity.CENTER);
            row.addView(mark, new LinearLayout.LayoutParams(dp(32), -2));
        }
        row.setOnClickListener(v -> {
            if (singleChoice) {
                checkedItem = index;
                for (int i = 0; i < list.getChildCount(); i++) {
                    LinearLayout other = (LinearLayout) list.getChildAt(i);
                    boolean on = i == index;
                    TextView name = (TextView) other.getChildAt(0);
                    name.setTextColor(on ? ACCENT : TEXT);
                    name.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    ((TextView) other.getChildAt(1)).setText(on ? "✓" : "");
                }
            }
            if (itemListener != null) itemListener.onClick(dialog, index);
            if (!singleChoice) dialog.dismiss();
        });
        return row;
    }

    private TextView button(AppDialog dialog, CharSequence label, int which, DialogInterface.OnClickListener listener, int color) {
        TextView button = text(label, 15, color, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(16), 0, dp(16), 0);
        button.setClickable(true);
        TypedValue ripple = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) button.setBackgroundResource(ripple.resourceId);
        button.setOnClickListener(v -> { if (listener != null) listener.onClick(dialog, which); dialog.dismiss(); });
        dialog.buttons.put(which, button);
        return button;
    }

    private TextView text(CharSequence value, int sp, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return view;
    }

    private int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    static void dismissAll(Context context) {
        for (WeakReference<AppDialog> ref : new ArrayList<>(dialogs)) {
            AppDialog dialog = ref.get();
            if (dialog != null && dialog.isShowing() && WindowTapGuard.owner(dialog.getContext()) == WindowTapGuard.owner(context)) dialog.dismiss();
        }
    }

    /** Clear dialogs left by a destroyed activity before another activity takes focus. */
    static void dismissOrphanedDialogs() {
        for (WeakReference<AppDialog> ref : new ArrayList<>(dialogs)) {
            AppDialog dialog = ref.get();
            Context owner = dialog == null ? null : WindowTapGuard.owner(dialog.getContext());
            if (dialog != null && dialog.isShowing() && owner instanceof android.app.Activity && ((android.app.Activity) owner).isDestroyed()) dialog.dismiss();
        }
    }

    static final class AppDialog extends Dialog {
        private final android.util.SparseArray<TextView> buttons = new android.util.SparseArray<>();
        AppDialog(Context context) {
            super(context);
            requestWindowFeature(Window.FEATURE_NO_TITLE);
        }
        /** One of DialogInterface.BUTTON_POSITIVE, BUTTON_NEGATIVE or BUTTON_NEUTRAL; null if that button was not added. */
        TextView getButton(int which) { return buttons.get(which); }
        @Override public void show() {
            super.show();
            Window window = getWindow();
            if (window == null) return;
            window.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(-1, -2);
            window.setDimAmount(.6f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setWindowAnimations(android.R.style.Animation_InputMethod);
        }
    }

    /** Lets content grow to its natural height but never past a share of the screen. */
    private static final class Capped extends FrameLayout {
        private final float share;
        Capped(Context context, float share) { super(context); this.share = share; }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int cap = (int) (getResources().getDisplayMetrics().heightPixels * share);
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
        }
    }

    private static final class Guard extends FrameLayout {
        private boolean ignore;
        private float x, y;
        Guard(Context context) { super(context); }
        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) { ignore = WindowTapGuard.ignoreDown(getContext(), getRootView(), event); x = event.getRawX(); y = event.getRawY(); }
            if (WindowTapGuard.moved(getContext(), x, y, event)) ignore = false;
            WindowTapGuard.recordUp(getContext(), getRootView(), event);
            if (ignore && event.getActionMasked() == MotionEvent.ACTION_UP) {
                ignore = false;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) ignore = false;
            return super.dispatchTouchEvent(event);
        }
    }
}
