package io.github.xiaochan;

import io.github.xiaocan.util.StoreNameMatcher;
import org.junit.jupiter.api.Test;

public class DumpStores {
    @Test
    public void dump() throws Exception {
        String a = "龙餐厅·徐福烩饭（海陵北路店）";
        String b = "龙餐馆·徐福烩饭(泰州大学城店)";
        String c = "龙餐厅·徐福烩饭";
        String d = "龙餐馆·徐福烩饭";

        System.out.println("sim(a, b) = " + StoreNameMatcher.calculateSimilarity(a, b));
        System.out.println("sim(a, c) = " + StoreNameMatcher.calculateSimilarity(a, c));
        System.out.println("sim(b, c) = " + StoreNameMatcher.calculateSimilarity(b, c));
        System.out.println("sim(b, d) = " + StoreNameMatcher.calculateSimilarity(b, d));
        System.out.println("sim(a, d) = " + StoreNameMatcher.calculateSimilarity(a, d));
        System.out.println("hasConflictingBranch(a, b) = " + StoreNameMatcher.hasConflictingBranch(a, b));
    }
}
