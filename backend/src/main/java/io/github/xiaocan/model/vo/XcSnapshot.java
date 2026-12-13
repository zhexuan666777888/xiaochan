package io.github.xiaocan.model.vo;

import io.github.xiaocan.model.StoreInfo;
import java.util.List;

/** 同一地址的满减视图。confirmedAt 仅记录完整周边列表的成功时间。 */
public record XcSnapshot(List<StoreInfo> stores, String source, long confirmedAt, long attemptedAt,
                         long nextCheckAt, long revision, boolean refreshing) {
    public boolean due() { return System.currentTimeMillis() >= nextCheckAt; }
}
