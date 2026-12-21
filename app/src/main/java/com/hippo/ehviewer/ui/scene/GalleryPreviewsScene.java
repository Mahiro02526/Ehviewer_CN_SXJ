/*
 * Copyright 2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.hippo.ehviewer.ui.scene;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Resources;
import android.os.Bundle;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;

import com.hippo.easyrecyclerview.EasyRecyclerView;
import com.hippo.easyrecyclerview.MarginItemDecoration;
import com.hippo.ehviewer.Analytics;
import com.hippo.ehviewer.EhApplication;
import com.hippo.ehviewer.R;
import com.hippo.ehviewer.Settings;
import com.hippo.ehviewer.client.EhClient;
import com.hippo.ehviewer.client.EhRequest;
import com.hippo.ehviewer.client.EhUrl;
import com.hippo.ehviewer.client.data.GalleryInfo;
import com.hippo.ehviewer.client.data.GalleryPreview;
import com.hippo.ehviewer.client.data.PreviewSet;
import com.hippo.ehviewer.client.exception.EhException;
import com.hippo.ehviewer.event.GalleryActivityEvent;
// [ENHANCEMENT] Preview total count, direct image-number jump, prefetch, layout & clarity
import com.hippo.ehviewer.enhancements.preview.PreviewEnhancements;
import com.hippo.ehviewer.enhancements.preview.PreviewJumpController;
import com.hippo.ehviewer.enhancements.preview.PreviewJumpDialog;
import com.hippo.ehviewer.enhancements.preview.PreviewJumpMath;
import com.hippo.ehviewer.enhancements.preview.PreviewLayoutHelper;
import com.hippo.ehviewer.enhancements.preview.PreviewPrefetchCoordinator;
import com.hippo.ehviewer.enhancements.preview.PreviewScrollBadgeHelper;
import com.hippo.ehviewer.ui.GalleryActivity;
import com.hippo.ehviewer.ui.MainActivity;
import com.hippo.scene.SceneFragment;
import com.hippo.widget.ContentLayout;
import com.hippo.widget.LoadImageView;
import com.hippo.widget.Slider;
import com.hippo.widget.recyclerview.AutoGridLayoutManager;
import com.hippo.lib.yorozuya.AssertUtils;
import com.hippo.lib.yorozuya.LayoutUtils;
import com.hippo.lib.yorozuya.ViewUtils;

import org.greenrobot.eventbus.EventBus;

import java.util.ArrayList;
import java.util.Locale;

public class GalleryPreviewsScene extends ToolbarScene implements EasyRecyclerView.OnItemClickListener {

    public static final String KEY_GALLERY_INFO = "gallery_info";
    private final static String KEY_HAS_FIRST_REFRESH = "has_first_refresh";

    /*---------------
     Whole life cycle
     ---------------*/
    @Nullable
    private EhClient mClient;
    @Nullable
    private GalleryInfo mGalleryInfo;

    /*---------------
     View life cycle
     ---------------*/
    @Nullable
    private EasyRecyclerView mRecyclerView;
    @Nullable
    private GalleryPreviewAdapter mAdapter;
    @Nullable
    private GalleryPreviewHelper mHelper;
    @Nullable
    private AutoGridLayoutManager mLayoutManager;
    // [ENHANCEMENT] Tracks preview density, pending exact image-number jumps, prefetch cache & live badge
    @Nullable
    private PreviewJumpController mJumpController;
    @Nullable
    private PreviewPrefetchCoordinator mPrefetchCoordinator;
    @Nullable
    private PreviewScrollBadgeHelper mScrollBadgeHelper;
    private int mPreviewScrollDirection = 1;
    private boolean mInitialLoadPending = true;
    @Nullable
    private String mPendingInlineThumbSet = null;

    private boolean mHasFirstRefresh = false;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Context context = getEHContext();
        AssertUtils.assertNotNull(context);
        mClient = EhApplication.getEhClient(context);
        onInit();
//        if (savedInstanceState == null) {
//            onInit();
//        } else {
//            onRestore(savedInstanceState);
//        }
    }

    private void onInit() {
        Bundle args = getArguments();
        if (args == null) {
            return;
        }

        mGalleryInfo = args.getParcelable(KEY_GALLERY_INFO);
        // [ENHANCEMENT] Initialize preview jump controller and cross-page prefetch coordinator
        mJumpController = new PreviewJumpController(mGalleryInfo);
        mPrefetchCoordinator = new PreviewPrefetchCoordinator(mClient, mGalleryInfo);
    }

    private void onRestore(@NonNull Bundle savedInstanceState) {
        mGalleryInfo = savedInstanceState.getParcelable(KEY_GALLERY_INFO);
        mHasFirstRefresh = savedInstanceState.getBoolean(KEY_HAS_FIRST_REFRESH);
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
//        super.onSaveInstanceState(outState);

//        boolean hasFirstRefresh;
//        if (mHelper != null && 1 == mHelper.getShownViewIndex()) {
//            hasFirstRefresh = false;
//        } else {
//            hasFirstRefresh = mHasFirstRefresh;
//        }
//        outState.putBoolean(KEY_HAS_FIRST_REFRESH, hasFirstRefresh);
//        outState.putParcelable(KEY_GALLERY_INFO, mGalleryInfo);
    }

    @Nullable
    @Override
    public View onCreateView3(LayoutInflater inflater,
                              @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        ContentLayout contentLayout = (ContentLayout) inflater.inflate(
                R.layout.scene_gallery_previews, container, false);
        // [ENHANCEMENT] Enable fast scroll in preview grid
        contentLayout.showFastScroll();
        mRecyclerView = contentLayout.getRecyclerView();

        Context context = getEHContext();
        AssertUtils.assertNotNull(context);
        Resources resources = context.getResources();

        mAdapter = new GalleryPreviewAdapter();
        mRecyclerView.setAdapter(mAdapter);
        int columnWidth = resources.getDimensionPixelOffset(Settings.getThumbSizeResId());
        AutoGridLayoutManager layoutManager = new AutoGridLayoutManager(context, columnWidth);
        layoutManager.setStrategy(AutoGridLayoutManager.STRATEGY_SUITABLE_SIZE);
        // [ENHANCEMENT] Apply user-selected fixed column count (e.g. 2 per row) or Auto
        PreviewLayoutHelper.applyColumns(layoutManager, context, columnWidth);
        mLayoutManager = layoutManager;
        mRecyclerView.setLayoutManager(layoutManager);
        mRecyclerView.setClipToPadding(false);
        mRecyclerView.setOnItemClickListener(this);
        // [ENHANCEMENT] Keep toolbar visible image range, floating scroll pill & adjacent page prefetch synced
        mScrollBadgeHelper = new PreviewScrollBadgeHelper(context, contentLayout, () -> {
            openPreviewJumpDialog();
            return kotlin.Unit.INSTANCE;
        });
        mRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy != 0) {
                    mPreviewScrollDirection = dy > 0 ? 1 : -1;
                }
                updatePreviewHeader();
                if (dy != 0 && mScrollBadgeHelper != null && mHelper != null) {
                    int[] range = PreviewEnhancements.getVisibleImageRange(mRecyclerView, mHelper.getData());
                    if (range != null) {
                        mScrollBadgeHelper.showRange(range[0], range[1], resolveTotalImages());
                    }
                }
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE && mPrefetchCoordinator != null && mHelper != null) {
                    int topPage = mHelper.getPageForTop();
                    if (topPage >= 0 && mHelper.getPages() > 1) {
                        mPrefetchCoordinator.prefetchAround(topPage, mHelper.getPages(), mPreviewScrollDirection);
                    }
                }
            }
        });
        int padding = LayoutUtils.dp2pix(context, 4);
        MarginItemDecoration decoration = new MarginItemDecoration(padding, padding, padding, padding, padding);
        mRecyclerView.addItemDecoration(decoration);
        decoration.applyPaddings(mRecyclerView);

        mHelper = new GalleryPreviewHelper();
        contentLayout.setHelper(mHelper);

        // Only refresh for the first time
        if (!mHasFirstRefresh) {
            mHasFirstRefresh = true;
            mHelper.firstRefresh();
        }

        return contentLayout;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();

        if (null != mHelper) {
            if (1 == mHelper.getShownViewIndex()) {
                mHasFirstRefresh = false;
            }
        }
        if (null != mScrollBadgeHelper) {
            mScrollBadgeHelper.destroy();
            mScrollBadgeHelper = null;
        }
        if (null != mPrefetchCoordinator) {
            mPrefetchCoordinator.cancelPrefetches();
        }
        if (null != mRecyclerView) {
            mRecyclerView.stopScroll();
            mRecyclerView = null;
        }
        mLayoutManager = null;

        mAdapter = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (null != mPrefetchCoordinator) {
            mPrefetchCoordinator.destroy();
            mPrefetchCoordinator = null;
        }
    }

    @Override
    public void onViewCreated(View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        setTitle(R.string.gallery_previews);
        setNavigationIcon(R.drawable.v_arrow_left_dark_x24);
        // [ENHANCEMENT] Display total image count and tap-to-jump subtitle in toolbar
        updatePreviewHeader();
    }

    // [ENHANCEMENT] Tapping toolbar title/subtitle opens direct image-number jump dialog
    @Override
    public void onClickListener(View view) {
        openPreviewJumpDialog();
    }

    @Override
    public int getMenuResId() {
        return R.menu.scene_gallery_previews;
    }

    @Override
    public boolean onMenuItemClick(MenuItem item) {
        Context context = getEHContext();
        if (null == context) {
            return false;
        }

        int id = item.getItemId();
        switch (id) {
            case R.id.action_preview_layout:
                // [ENHANCEMENT] Open Preview Layout (2/3/4/5/Auto) & Clarity controls
                openPreviewDisplayDialog();
                return true;
            case R.id.action_go_to:
                // [ENHANCEMENT] Open direct image-number jump dialog instead of raw preview-page slider
                openPreviewJumpDialog();
                return true;
        }
        return false;
    }

    @Override
    public void onNavigationClick(View view) {
        onBackPressed();
    }

    @Override
    public boolean onItemClick(EasyRecyclerView parent, View view, int position, long id) {
        Context context = getEHContext();
        if (null != context && null != mHelper && null != mGalleryInfo) {
            GalleryPreview p = mHelper.getDataAtEx(position);
            if (p != null) {
                try {
                    Intent intent = new Intent(context, GalleryActivity.class);
                    intent.setAction(GalleryActivity.ACTION_EH);
                    intent.putExtra(GalleryActivity.DATA_IN_EVENT, true);
//                    intent.putExtra(GalleryActivity.KEY_PAGE, p.getPosition());
                    startActivity(intent);
                    EventBus.getDefault().postSticky(new GalleryActivityEvent(p.getPosition(), mGalleryInfo));
                } catch (RuntimeException e) {
                    Analytics.recordException(e);
                }
            }
        }
        return true;
    }

    private class GalleryPreviewHolder extends RecyclerView.ViewHolder {

        public LoadImageView image;
        public TextView text;

        public GalleryPreviewHolder(View itemView) {
            super(itemView);

            image = (LoadImageView) itemView.findViewById(R.id.image);
            text = (TextView) itemView.findViewById(R.id.text);
        }
    }

    private class GalleryPreviewAdapter extends RecyclerView.Adapter<GalleryPreviewHolder> {

        private final LayoutInflater mInflater;

        public GalleryPreviewAdapter() {
            mInflater = getLayoutInflater2();
            AssertUtils.assertNotNull(mInflater);
        }

        @Override
        public GalleryPreviewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            return new GalleryPreviewHolder(mInflater.inflate(R.layout.item_gallery_preview, parent, false));
        }

        @Override
        @SuppressLint("SetTextI18n")
        public void onBindViewHolder(GalleryPreviewHolder holder, int position) {
            if (null != mHelper) {
                GalleryPreview preview = mHelper.getDataAtEx(position);
                if (preview != null) {
                    preview.load(holder.image);
                    holder.text.setText(Integer.toString(preview.getPosition() + 1));
                }
            }
        }

        @Override
        public int getItemCount() {
            return mHelper != null ? mHelper.size() : 0;
        }
    }

    private class GalleryPreviewHelper extends ContentLayout.ContentHelper<GalleryPreview> {

        @Override
        protected void getPageData(final int taskId, int type, int page) {
            MainActivity activity = getActivity2();
            if (null == activity || null == mClient || null == mGalleryInfo) {
                try {
                    onGetException(taskId, new EhException(getString(R.string.error_cannot_find_gallery)));
                } catch (IllegalStateException ignore) {

                }
                return;
            }

            // [ENHANCEMENT] Serve prefetched / GalleryDetail-seeded preview page instantly unless explicit refresh
            boolean allowCache = mInitialLoadPending || (type != TYPE_REFRESH && type != TYPE_REFRESH_PAGE);
            mInitialLoadPending = false;
            if (allowCache && mPendingInlineThumbSet == null && mPrefetchCoordinator != null) {
                Pair<PreviewSet, Integer> cached = mPrefetchCoordinator.getCachedPage(page);
                if (cached != null) {
                    if (mRecyclerView != null) {
                        mRecyclerView.post(() -> onGetPreviewSetSuccess(cached, taskId, page));
                    } else {
                        onGetPreviewSetSuccess(cached, taskId, page);
                    }
                    return;
                }
            } else if (!allowCache && mPrefetchCoordinator != null) {
                mPrefetchCoordinator.invalidatePage(page);
            }

            String inlineSet = mPendingInlineThumbSet;
            mPendingInlineThumbSet = null;
            String url = PreviewLayoutHelper.buildPreviewPageUrl(mGalleryInfo.gid, mGalleryInfo.token, page, inlineSet);
            EhRequest request = new EhRequest();
            request.setMethod(EhClient.METHOD_GET_PREVIEW_SET);
            request.setCallback(new GetPreviewSetListener(getContext(),
                    activity.getStageId(), getTag(), taskId, page));
            request.setArgs(url);
            mClient.execute(request);
        }

        @Override
        protected void getPageData(int taskId, int type, int page, String append) {
            // empty
        }

        @Override
        protected void getExPageData(int pageAction, int taskId, int page) {
            MainActivity activity = getActivity2();
            if (null == activity || null == mClient || null == mGalleryInfo) {
                onGetException(taskId, new EhException(getString(R.string.error_cannot_find_gallery)));
                return;
            }

            if (mPendingInlineThumbSet == null && mPrefetchCoordinator != null) {
                Pair<PreviewSet, Integer> cached = mPrefetchCoordinator.getCachedPage(page);
                if (cached != null) {
                    if (mRecyclerView != null) {
                        mRecyclerView.post(() -> onGetPreviewSetSuccess(cached, taskId, page));
                    } else {
                        onGetPreviewSetSuccess(cached, taskId, page);
                    }
                    return;
                }
            }

            String inlineSet = mPendingInlineThumbSet;
            mPendingInlineThumbSet = null;
            String url = PreviewLayoutHelper.buildPreviewPageUrl(mGalleryInfo.gid, mGalleryInfo.token, page, inlineSet);
            EhRequest request = new EhRequest();
            request.setMethod(EhClient.METHOD_GET_PREVIEW_SET);
            request.setCallback(new GetPreviewSetListener(getContext(),
                    activity.getStageId(), getTag(), taskId, page));
            request.setArgs(url);
            mClient.execute(request);
        }

        @Override
        protected Context getContext() {
            return GalleryPreviewsScene.this.getEHContext();
        }

        @Override
        protected void notifyDataSetChanged() {
            if (mAdapter != null) {
                mAdapter.notifyDataSetChanged();
            }
        }

        @Override
        protected void notifyItemRangeRemoved(int positionStart, int itemCount) {
            if (mAdapter != null) {
                mAdapter.notifyItemRangeRemoved(positionStart, itemCount);
            }
        }

        @Override
        protected void notifyItemRangeInserted(int positionStart, int itemCount) {
            if (mAdapter != null) {
                mAdapter.notifyItemRangeInserted(positionStart, itemCount);
            }
        }

        @Override
        protected boolean isDuplicate(GalleryPreview d1, GalleryPreview d2) {
            return false;
        }
    }

    // [ENHANCEMENT] Shared helpers for total count header and direct image-number jump
    private int resolveTotalImages() {
        int galleryPages = mGalleryInfo != null ? mGalleryInfo.pages : 0;
        int previewPages = mHelper != null ? mHelper.getPages() : 0;
        int loadedCount = mHelper != null ? mHelper.size() : 0;
        int perPage = mJumpController != null
                ? mJumpController.getPreviewPerPage(galleryPages, previewPages)
                : PreviewJumpMath.DEFAULT_PREVIEW_PER_PAGE;
        return PreviewJumpMath.resolveTotalImages(galleryPages, previewPages, perPage, loadedCount);
    }

    private void updatePreviewHeader() {
        PreviewEnhancements.updatePreviewHeader(
                getView(),
                getEHContext(),
                mRecyclerView,
                mHelper != null ? mHelper.getData() : null,
                resolveTotalImages()
        );
    }

    private void openGalleryReaderAt(int imageIndexZeroBased) {
        Context context = getEHContext();
        if (context == null || mGalleryInfo == null) {
            return;
        }
        try {
            Intent intent = new Intent(context, GalleryActivity.class);
            intent.setAction(GalleryActivity.ACTION_EH);
            intent.putExtra(GalleryActivity.DATA_IN_EVENT, true);
            startActivity(intent);
            EventBus.getDefault().postSticky(new GalleryActivityEvent(imageIndexZeroBased, mGalleryInfo));
        } catch (RuntimeException e) {
            Analytics.recordException(e);
        }
    }

    private void openPreviewJumpDialog() {
        Context context = getEHContext();
        if (context == null || mHelper == null) {
            return;
        }
        int totalPreviewPages = mHelper.getPages();
        int totalImages = resolveTotalImages();
        if (totalImages <= 0 || !mHelper.canGoTo()) {
            return;
        }
        if (mJumpController == null) {
            mJumpController = new PreviewJumpController(mGalleryInfo);
        }
        int perPage = mJumpController.getPreviewPerPage(totalImages, totalPreviewPages);
        int currentImage = PreviewEnhancements.getTopVisibleImageOneBased(mRecyclerView, mHelper.getData());
        PreviewJumpDialog.show(
                context,
                totalImages,
                totalPreviewPages,
                perPage,
                currentImage,
                new PreviewJumpDialog.Listener() {
                    @Override
                    public void onJumpToImageInPreview(@NonNull PreviewJumpMath.JumpTarget target) {
                        if (mHelper == null) return;
                        if (mJumpController != null && mJumpController.tryJumpWithinLoadedItems(
                                mRecyclerView, mHelper.getData(), target.getImageIndexZeroBased())) {
                            updatePreviewHeader();
                            return;
                        }
                        if (mJumpController != null) {
                            mJumpController.setPendingTargetImageIndex(target.getImageIndexZeroBased());
                        }
                        if (target.getPreviewPageZeroBased() >= 0
                                && (totalPreviewPages <= 0 || target.getPreviewPageZeroBased() < totalPreviewPages)) {
                            mHelper.goTo(target.getPreviewPageZeroBased());
                        } else {
                            showTip(R.string.error_out_of_range, LENGTH_LONG);
                        }
                    }

                    @Override
                    public void onOpenReaderAtImage(int imageIndexZeroBased) {
                        openGalleryReaderAt(imageIndexZeroBased);
                    }
                }
        );
    }

    private void openPreviewDisplayDialog() {
        Context context = getEHContext();
        if (context == null) {
            return;
        }
        PreviewLayoutHelper.showDisplayDialog(context, (columnsChanged, sharpenChanged, largeModeChanged, largeModeEnabled) -> {
            if (columnsChanged && mLayoutManager != null && mRecyclerView != null) {
                int fallbackWidth = context.getResources().getDimensionPixelOffset(Settings.getThumbSizeResId());
                PreviewLayoutHelper.applyColumns(mLayoutManager, context, fallbackWidth);
                mRecyclerView.requestLayout();
                if (mAdapter != null) {
                    mAdapter.notifyDataSetChanged();
                }
                updatePreviewHeader();
            } else if (sharpenChanged && mAdapter != null) {
                mAdapter.notifyDataSetChanged();
            }
            if (largeModeChanged) {
                mPendingInlineThumbSet = largeModeEnabled ? "ts_l" : "ts_m";
                if (mPrefetchCoordinator != null) {
                    mPrefetchCoordinator.clearCache();
                }
                if (mHelper != null) {
                    mHelper.refresh();
                }
            }
        });
    }

    private void onGetPreviewSetSuccess(Pair<PreviewSet, Integer> result, int taskId, int requestedPage) {
        if (null != mHelper && mHelper.isCurrentTask(taskId) && null != mGalleryInfo) {
            PreviewSet previewSet = result.first;
            int size = previewSet.size();
            ArrayList<GalleryPreview> list = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                list.add(previewSet.getGalleryPreview(mGalleryInfo.gid, i));
            }

            // [ENHANCEMENT] Track actual preview page density before updating adapter
            if (mJumpController != null && size > 0) {
                int lastPos = list.get(size - 1).getPosition();
                boolean isLastPage = mGalleryInfo.pages > 0 && (lastPos + 1 >= mGalleryInfo.pages);
                mJumpController.recordLoadedPage(size, result.second, isLastPage);
            }

            mHelper.onGetPageData(taskId, result.second, 0, list);

            // [ENHANCEMENT] Cache loaded page under its exact requestedPage and prefetch adjacent pages
            if (mPrefetchCoordinator != null) {
                mPrefetchCoordinator.putLoadedPage(requestedPage, result);
                mPrefetchCoordinator.prefetchAround(requestedPage, result.second, mPreviewScrollDirection);
            }

            // [ENHANCEMENT] Scroll & highlight exact target thumbnail after a jump, then sync header
            if (mRecyclerView != null) {
                mRecyclerView.post(() -> {
                    if (mJumpController != null && mHelper != null) {
                        mJumpController.consumeAndScrollIfPending(mRecyclerView, mHelper.getData());
                    }
                    updatePreviewHeader();
                });
            } else {
                updatePreviewHeader();
            }
        }
    }

    private void onGetPreviewSetFailure(Exception e, int taskId) {
        if (mHelper != null && mHelper.isCurrentTask(taskId)) {
            if (mJumpController != null) {
                mJumpController.clearPendingTarget();
            }
            mHelper.onGetException(taskId, e);
        }
    }

    private static class GetPreviewSetListener extends EhCallback<GalleryPreviewsScene, Pair<PreviewSet, Integer>> {

        private final int mTaskId;
        private final int mRequestedPage;

        public GetPreviewSetListener(Context context, int stageId, String sceneTag, int taskId, int requestedPage) {
            super(context, stageId, sceneTag);
            mTaskId = taskId;
            mRequestedPage = requestedPage;
        }

        @Override
        public void onSuccess(Pair<PreviewSet, Integer> result) {
            GalleryPreviewsScene scene = getScene();
            if (scene != null) {
                scene.onGetPreviewSetSuccess(result, mTaskId, mRequestedPage);
            }
        }

        @Override
        public void onFailure(Exception e) {
            GalleryPreviewsScene scene = getScene();
            if (scene != null) {
                scene.onGetPreviewSetFailure(e, mTaskId);
            }
        }

        @Override
        public void onCancel() {

        }

        @Override
        public boolean isInstance(SceneFragment scene) {
            return scene instanceof GalleryPreviewsScene;
        }
    }

    private class GoToDialogHelper implements View.OnClickListener,
            DialogInterface.OnDismissListener {

        private final int mPages;
        private final int mCurrentPage;

        @Nullable
        private Slider mSlider;
        @Nullable
        private Dialog mDialog;

        private GoToDialogHelper(int pages, int currentPage) {
            mPages = pages;
            mCurrentPage = currentPage;
        }

        public void setDialog(@NonNull AlertDialog dialog) {
            mDialog = dialog;

            ((TextView) ViewUtils.$$(dialog, R.id.start)).setText(String.format(Locale.US, "%d", 1));
            ((TextView) ViewUtils.$$(dialog, R.id.end)).setText(String.format(Locale.US, "%d", mPages));
            mSlider = (Slider) ViewUtils.$$(dialog, R.id.slider);
            mSlider.setRange(1, mPages);
            mSlider.setProgress(mCurrentPage + 1);

            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(this);
            dialog.setOnDismissListener(this);
        }

        @Override
        public void onClick(View v) {
            if (null == mSlider) {
                return;
            }

            int page = mSlider.getProgress() - 1;
            if (page >= 0 && page < mPages && mHelper != null) {
                mHelper.goTo(page);
                if (mDialog != null) {
                    mDialog.dismiss();
                    mDialog = null;
                }
            } else {
                showTip(R.string.error_out_of_range, LENGTH_LONG);
            }
        }

        @Override
        public void onDismiss(DialogInterface dialog) {
            mDialog = null;
            mSlider = null;
        }
    }
}
