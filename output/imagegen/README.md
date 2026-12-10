# 前端风格方案图

以下图片用于选择 Vue 界面的视觉方向；尚未实现前端页面。界面实际显示的目录、文件、FAT 和磁盘块状态将在开发时由后端接口提供。

- 模型：`gpt-image-2`
- 方式：`imagegen` 技能自带 CLI，调用用户指定的兼容 Image API
- 接口地址：`https://api.mxzzz.xyz/v1`
- 日期：2026-11-24
- 图片参数：1536 × 1024，medium，PNG
- 项目内不保存 API 密钥

| 方案 | 风格 | 图片 | 完整提示词 |
| --- | --- | --- | --- |
| 1 | 浅色简洁 | [查看图片](style-a-light.png) | [提示词](style-a-prompt.txt) |
| 2 | 深色工作台 | [查看图片](style-b-dark.png) | [提示词](style-b-prompt.txt) |
| 3 | 暖色学院风 | [查看图片](style-c-warm.png) | [提示词](style-c-prompt.txt) |

三个方案都围绕题目五的文件管理器展开：目录树、文件列表、读写操作、文件属性和模拟磁盘块展示。保留用户选定方案后再开始 Vue 实现。
