# Vultr 控制台（安卓版）

在手机上管理 Vultr 云主机并直接连接：填写自己的 Vultr API Key，一键创建实例、自动部署 Xray（VLESS + REALITY），自动导入节点并启动 VPN。也可以导入已有的 `vless://` 链接。

> 本项目是基于 [v2rayNG](https://github.com/2dust/v2rayNG) `2.4.5` 的第三方修改版，遵循 **GPL-3.0** 协议发布，与 v2rayNG 官方无关。VPN 内核与节点管理能力来自 v2rayNG，本项目新增 Vultr 管理功能。

## 功能（首版）

- 填写 / 更换 / 清除自己的 Vultr API Key（加密保存在本机，不写入日志）
- 查看账户余额、实例列表与状态
- 一键创建实例（`vc2-1c-1gb` + Debian 12，可选机房）、自动 SSH 部署、自动导入节点、自动连接
- 销毁实例（只有销毁才停止计费）、销毁全部
- 导入已有 `vless://` 链接并连接

## 下载

到 [Releases](https://github.com/qq1174565384/vultr-console-android/releases) 下载 universal APK 安装。

## 使用

1. 安装 APK，首次打开按提示允许 VPN。
2. 在 Vultr 控制台（网页）头像 → API → Enable API，复制 Personal Access Token。
3. 打开 App → 填写 API Key → 验证并保存。
4. 首页选择机房 → 「创建并连接」，等待自动部署完成。
5. 用完后在实例卡片点「销毁」停止计费（关机不等于停止计费）。

## 构建

云端构建，无需本地 Android 环境。推送到 `main` 或手动运行 GitHub Actions 的 `Build APK`，产物在 Actions artifact 中；手动填写 `release_tag` 会创建 GitHub Release。

构建依赖与 v2rayNG 上游一致：Android SDK 37.1、build-tools 37.0.0、NDK 30.0.16248370、Java 21、`AndroidLibXrayLite` 子模块与 `libv2ray.aar`。

## 已知限制

- Vultr 不支持给已存在的实例追加 SSH Key：App 只能部署「自己创建的实例」；旧实例请使用「导入 vless 链接」。
- 首版固定套餐 `vc2-1c-1gb` + Debian 12，不含空闲自动销毁。
- 实例按小时计费，请及时销毁。

## 上游与协议

- 上游：https://github.com/2dust/v2rayNG （tag `2.4.5`）
- 协议：GPL-3.0，见 [LICENSE](LICENSE)
- 本项目为个人自用的非官方修改版，不对 v2rayNG 官方承担任何责任。
