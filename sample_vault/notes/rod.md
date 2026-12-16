---
schema_version: 1
id: 08b559c8-49e1-4e0e-8504-43e32471d8fa
type: note
title: 钢管切割
created_at: 2026-12-15T10:00:00+08:00
updated_at: 2026-12-15T10:00:00+08:00
---

# 钢管切割

整根长 4，长度 1 到 4 的售价分别为 1、5、8、9。横切不计成本，怎样卖收益最大？

## 逐段尝试第一刀

枚举第一段长度 $i$，余下长度 $j-i$ 的最优收益已保存在 `best[j-i]` 中。

```cpp
#include <algorithm>
#include <iostream>
#include <vector>

int main() {
    std::vector<int> price{0, 1, 5, 8, 9};
    std::vector<int> best(5);
    for (int j = 1; j <= 4; ++j) {
        for (int i = 1; i <= j; ++i) {
            // 比较所有首段长度
            best[j] = std::max(best[j], price[i] + best[j - i]);
        }
    }
    std::cout << best[4] << '\n';
}
```

两段长度 2 可以卖 10，比整根卖多 1。选中上面的循环，复制到围栏外的空行，检查缩进与中文注释。
