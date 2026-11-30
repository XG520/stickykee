// 兼容入口：路由实现已迁移到 ./router/ 目录（Web / APK 终端分离）。
// 历史引用（main.js、utils/browserCommands.js、components/cards/CodeCard.vue）保持不变，
// 统一从这里拿到同一个路由实例。新增逻辑请直接改 ./router/ 下的文件。
export { default } from './router/index.js'
