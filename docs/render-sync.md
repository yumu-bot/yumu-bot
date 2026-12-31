# 渲染双线开发记录

## 2026-12-31 基线

`yumu/master` 继续配合 `yumu-image/master` 开发. Kotlin 本地渲染保留在 `yumu/move-draw-to-kt`, 暂不合入 `master`.

| 仓库 / 分支 | 本地提交 | 用途 |
| --- | --- | --- |
| yumu / master | `8e74e263525de63eaf7ae2646d6e11e54b0d1918` | 已进入 Kotlin 分支的主线节点, 即本次 merge-base |
| yumu / move-draw-to-kt | `609f6071046a735982a788dc301baa1ad8093614` | 归档前的代码节点, 含 LXNS 资源域名配置和 !x 封面落盘 |
| yumu-image / master | `502904e1013b34006bb478263d50e00562d7e437` | JS 增量对照起点, 年度总结 Z 面板已在 yumu 的 `8a4c45281` 同步 |

## 下次同步

在 yumu 根目录执行, 假设两个仓库同级. 以下只更新远程跟踪引用并查看差异, 不切换或合并分支.

```sh
git fetch github
git -C ../yumu-image fetch github
git log --oneline 8e74e263525de63eaf7ae2646d6e11e54b0d1918..github/master
git log --oneline 609f6071046a735982a788dc301baa1ad8093614..move-draw-to-kt
git -C ../yumu-image log --oneline 502904e1013b34006bb478263d50e00562d7e437..github/master
git -C ../yumu-image diff --stat 502904e1013b34006bb478263d50e00562d7e437 github/master
```

1. 从最新 `move-draw-to-kt` 创建临时整合分支, 在该分支执行 `git merge github/master`. 保留主线业务和参数变化, 渲染入口保留 Kotlin 本地实现, 不恢复旧 WebSocket 调用.
2. JS 是独立仓库, 不直接合并 Git 历史. 按上面的 JS 增量逐项核对面板注册, 模板, 卡片和公共工具, 将需要的变化移植到 Kotlin. 用相同输入和素材对照两端输出.
3. 将整合结果先合回 `move-draw-to-kt`. 追加记录三个新节点和暂未移植的变更, 下次从新节点开始对照. 只有决定切换主线渲染时, 才向 `master` 提交合并请求.
