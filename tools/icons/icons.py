# Источник правды для значков Glass FM.
#
# Стиль «двухтоновое стекло»: сетка 24×24, живое поле 2–22, линия 1.75 со скруглёнными
# концами и стыками, плюс мягкая заливка главной формы (прозрачность SOFT) — она берёт тот же
# цвет, что и линия (Icon(tint=…) красит весь значок, сохраняя прозрачность), поэтому значок
# одинаково хорош в тёмной и светлой теме и в цвете акцента. Мелкие детали — сплошной заливкой.
#
# Генерирует Kotlin (ImageVector) и SVG-лист для проверки глазами:
#   python3 tools/icons/icons.py core/designsystem/src/main/kotlin/app/glassfm/core/designsystem/GlassIcons.kt
# Посмотреть отрисовку Compose: tools/ui-preview/run.sh icons icons-light
import math

LINE, SOLID, SOFT = "line", "solid", "soft"
STROKE = 1.75
SOFT_ALPHA = 0.22


def f(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def C(cx, cy, r):
    """Окружность."""
    return f"M{f(cx - r)} {f(cy)} a{f(r)} {f(r)} 0 1 0 {f(2 * r)} 0 a{f(r)} {f(r)} 0 1 0 {f(-2 * r)} 0 Z"


def RR(x, y, w, h, r):
    """Прямоугольник со скруглением r."""
    r = min(r, w / 2, h / 2)
    return (f"M{f(x + r)} {f(y)} H{f(x + w - r)} a{f(r)} {f(r)} 0 0 1 {f(r)} {f(r)} V{f(y + h - r)} "
            f"a{f(r)} {f(r)} 0 0 1 {f(-r)} {f(r)} H{f(x + r)} a{f(r)} {f(r)} 0 0 1 {f(-r)} {f(-r)} V{f(y + r)} "
            f"a{f(r)} {f(r)} 0 0 1 {f(r)} {f(-r)} Z")


def DOT(cx, cy, r=1.15):
    return (C(cx, cy, r), SOLID)


def gear(cx, cy, outer, inner, teeth, top=0.38):
    """Шестерня: зубцы с плоской вершиной (доля [top] шага) и скатами."""
    pts = []
    step = 2 * math.pi / teeth
    for k in range(teeth):
        a = k * step - math.pi / 2
        for frac, r in ((0.0, inner), (0.18, outer), (0.18 + top, outer), (0.36 + top, inner)):
            ang = a + frac * step
            pts.append((cx + r * math.cos(ang), cy + r * math.sin(ang)))
    return "M" + " L".join(f"{f(x)} {f(y)}" for x, y in pts) + " Z"


def star(cx, cy, ro, ri, n=5, rot=-90):
    pts = []
    for k in range(2 * n):
        r = ro if k % 2 == 0 else ri
        ang = math.radians(rot + k * 180 / n)
        pts.append((cx + r * math.cos(ang), cy + r * math.sin(ang)))
    return "M" + " L".join(f"{f(x)} {f(y)}" for x, y in pts) + " Z"


def sparkle(cx, cy, r, waist=0.22):
    """Четырёхлучевая искра с вогнутыми гранями."""
    w = r * waist
    return (f"M{f(cx)} {f(cy - r)} Q{f(cx + w)} {f(cy - w)} {f(cx + r)} {f(cy)} Q{f(cx + w)} {f(cy + w)} {f(cx)} {f(cy + r)} "
            f"Q{f(cx - w)} {f(cy + w)} {f(cx - r)} {f(cy)} Q{f(cx - w)} {f(cy - w)} {f(cx)} {f(cy - r)} Z")


# Повторяющиеся формы
FOLDER = "M3 7.6 A2.1 2.1 0 0 1 5.1 5.5 H9.3 A1.5 1.5 0 0 1 10.36 5.94 L11.9 7.5 H18.9 A2.1 2.1 0 0 1 21 9.6 V17.4 A2.1 2.1 0 0 1 18.9 19.5 H5.1 A2.1 2.1 0 0 1 3 17.4 Z"
FOLDER_POCKET = "M3 10.5 H21 V17.4 A2.1 2.1 0 0 1 18.9 19.5 H5.1 A2.1 2.1 0 0 1 3 17.4 Z"
PAGE = "M14.2 3 H7.1 A2.1 2.1 0 0 0 5 5.1 V18.9 A2.1 2.1 0 0 0 7.1 21 H16.9 A2.1 2.1 0 0 0 19 18.9 V7.8 Z"
FOLD = "M14 3.2 V6.8 A1.2 1.2 0 0 0 15.2 8 H18.8"
EYE = "M2.6 12 C4.8 7.6 8.1 5.6 12 5.6 C15.9 5.6 19.2 7.6 21.4 12 C19.2 16.4 15.9 18.4 12 18.4 C8.1 18.4 4.8 16.4 2.6 12 Z"
BOX_LID = RR(3, 4, 18, 4.6, 1.6)
BOX_BODY = "M4.6 8.6 V18 A2 2 0 0 0 6.6 20 H17.4 A2 2 0 0 0 19.4 18 V8.6"
BOX_BODY_SOFT = "M4.6 8.6 H19.4 V18 A2 2 0 0 1 17.4 20 H6.6 A2 2 0 0 1 4.6 18 Z"
TRIANGLE = "M10.27 4.3 L2.75 17.4 A2 2 0 0 0 4.48 20.4 H19.52 A2 2 0 0 0 21.25 17.4 L13.73 4.3 A2 2 0 0 0 10.27 4.3 Z"
SHIELD = "M12 3.2 L19.2 6.1 V11.4 C19.2 15.9 16.3 19.3 12 20.8 C7.7 19.3 4.8 15.9 4.8 11.4 V6.1 Z"
TRASH_BODY = "M6.2 7 L7.15 19.15 A2 2 0 0 0 9.14 21 H14.86 A2 2 0 0 0 16.85 19.15 L17.8 7 Z"
STAR = star(12, 12.4, 9.3, 4.1)

ICONS = {
    # имя: (описание, [(path, вид)])
    "Menu": ("Меню", [("M4 7 H20 M4 12 H20 M4 17 H14", LINE)]),
    "Back": ("Назад", [("M19 12 H5.5 M11 6 L5 12 L11 18", LINE)]),
    "Forward": ("Вперёд", [("M5 12 H18.5 M13 6 L19 12 L13 18", LINE)]),
    "Up": ("Вверх", [("M12 19 V5.5 M6 11 L12 5 L18 11", LINE)]),
    "Chevron": ("Дальше", [("M9.5 6 L15.5 12 L9.5 18", LINE)]),
    "Expand": ("Развернуть", [("M6 9.5 L12 15.5 L18 9.5", LINE)]),
    "Collapse": ("Свернуть", [("M6 14.5 L12 8.5 L18 14.5", LINE)]),
    "Close": ("Закрыть", [("M6.5 6.5 L17.5 17.5 M17.5 6.5 L6.5 17.5", LINE)]),
    "Done": ("Готово", [("M5 12.6 L9.8 17.4 L19 7.6", LINE)]),
    "More": ("Ещё", [DOT(12, 5.4, 1.7), DOT(12, 12, 1.7), DOT(12, 18.6, 1.7)]),
    "Plus": ("Создать", [("M12 5 V19 M5 12 H19", LINE)]),
    "Search": ("Поиск", [(C(10.6, 10.6, 6.4), SOFT), (C(10.6, 10.6, 6.4) + " M15.3 15.3 L20 20", LINE)]),
    "Filter": ("Фильтр", [("M4 5.2 H20 L14 12.6 V18.4 L10 20.4 V12.6 Z", SOFT), ("M4 5.2 H20 L14 12.6 V18.4 L10 20.4 V12.6 Z", LINE)]),
    "Refresh": ("Обновить", [("M20.2 12 a8.2 8.2 0 1 1 -2.4 -5.8 L20.2 8.6 M20.2 3.8 V8.6 H15.4", LINE)]),
    "Undo": ("Отменить", [("M9 14.5 L4 9.5 L9 4.5 M4 9.5 H14.5 a5.5 5.5 0 0 1 0 11 H11", LINE)]),
    "Redo": ("Повторить", [("M15 14.5 L20 9.5 L15 4.5 M20 9.5 H9.5 a5.5 5.5 0 0 0 0 11 H13", LINE)]),
    "Folder": ("Папка", [(FOLDER_POCKET, SOFT), (FOLDER + " M3 10.5 H21", LINE)]),
    "FolderPlus": ("Новая папка", [(FOLDER_POCKET, SOFT), (FOLDER + " M12 12.2 V17.2 M9.5 14.7 H14.5", LINE)]),
    "File": ("Файл", [(PAGE, SOFT), (PAGE + " " + FOLD, LINE)]),
    "FilePlus": ("Новый файл", [(PAGE, SOFT), (PAGE + " " + FOLD + " M12 11.5 V17.5 M9 14.5 H15", LINE)]),
    "Document": ("Документ", [(PAGE, SOFT), (PAGE + " " + FOLD + " M8.6 12.6 H15.4 M8.6 16.4 H13", LINE)]),
    "Copy": ("Копировать", [
        (RR(8.6, 8.6, 11.9, 12.4, 2.2), SOFT),
        (RR(8.6, 8.6, 11.9, 12.4, 2.2) + " M6 15.4 H5.6 A2.1 2.1 0 0 1 3.5 13.3 V5.1 A2.1 2.1 0 0 1 5.6 3 H13.8 A2.1 2.1 0 0 1 15.9 5.1 V5.6", LINE)]),
    "Cut": ("Вырезать", [
        (C(6.2, 6.3, 2.9) + " " + C(6.2, 17.7, 2.9), SOFT),
        (C(6.2, 6.3, 2.9) + " " + C(6.2, 17.7, 2.9) + " M20.5 4.2 L8.3 15.7 M14.6 14.2 L20.5 19.8 M8.3 8.3 L12.1 11.8", LINE)]),
    "Paste": ("Вставить", [
        (RR(4.8, 4.4, 14.4, 17.1, 2.4), SOFT),
        ("M8.4 4.4 H6.9 A2.1 2.1 0 0 0 4.8 6.5 V19.4 A2.1 2.1 0 0 0 6.9 21.5 H17.1 A2.1 2.1 0 0 0 19.2 19.4 V6.5 A2.1 2.1 0 0 0 17.1 4.4 H15.6 "
         + RR(8.6, 2.5, 6.8, 3.8, 1.3), LINE)]),
    "Trash": ("Удалить", [(TRASH_BODY, SOFT), (TRASH_BODY + " M3.8 7 H20.2 M9.4 7 V4.9 A1.4 1.4 0 0 1 10.8 3.5 H13.2 A1.4 1.4 0 0 1 14.6 4.9 V7 M10.1 11 V16.8 M13.9 11 V16.8", LINE)]),
    "Restore": ("Восстановить", [
        (C(12, 12, 8.6), SOFT),
        ("M3.4 12 a8.6 8.6 0 1 0 2.52 -6.08 L3.4 8.4 M3.4 3.6 V8.4 H8.2 M12 7.8 V12 L14.8 13.6", LINE)]),
    "Edit": ("Переименовать", [
        ("M16.3 3.9 a2.2 2.2 0 0 1 3.11 3.11 L8.4 18.02 L3.9 19.6 L5.48 15.1 Z", SOFT),
        ("M16.3 3.9 a2.2 2.2 0 0 1 3.11 3.11 L8.4 18.02 L3.9 19.6 L5.48 15.1 Z M14.3 5.9 L17.6 9.2 M12.5 20 H20", LINE)]),
    "Share": ("Поделиться", [
        (C(17.6, 5.6, 2.6) + " " + C(6.4, 12, 2.6) + " " + C(17.6, 18.4, 2.6), SOFT),
        (C(17.6, 5.6, 2.6) + " " + C(6.4, 12, 2.6) + " " + C(17.6, 18.4, 2.6) + " M8.7 10.7 L15.3 6.9 M8.7 13.3 L15.3 17.1", LINE)]),
    "Info": ("Свойства", [(C(12, 12, 9), SOFT), (C(12, 12, 9) + " M12 11 V16.6", LINE), DOT(12, 7.7)]),
    "Warning": ("Внимание", [(TRIANGLE, SOFT), (TRIANGLE + " M12 9.4 V13.6", LINE), DOT(12, 16.9)]),
    "Archive": ("Сжать", [(BOX_LID, SOFT), (BOX_BODY_SOFT, SOFT), (BOX_LID + " " + BOX_BODY + " M10 12.6 H14", LINE)]),
    "Extract": ("Распаковать", [(BOX_LID, SOFT), (BOX_LID + " " + BOX_BODY + " M12 17.6 V11.6 M9.4 14.1 L12 11.5 L14.6 14.1", LINE)]),
    "Tab": ("Вкладка", [
        ("M5.5 4.5 H11.6 V9.6 H3 V7 A2.5 2.5 0 0 1 5.5 4.5 Z", SOFT),
        (RR(3, 4.5, 18, 15, 2.5) + " M3 9.6 H21 M11.6 4.5 V9.6", LINE)]),
    "Split": ("Разделить окно", [("M6 4 H12 V20 H6 A2.5 2.5 0 0 1 3.5 17.5 V6.5 A2.5 2.5 0 0 1 6 4 Z", SOFT), (RR(3.5, 4, 17, 16, 2.5) + " M12 4 V20", LINE)]),
    "ToPane": ("В другую панель", [(RR(13.6, 4, 6.9, 16, 2.2), SOFT), (RR(13.6, 4, 6.9, 16, 2.2) + " M3.5 12 H10.4 M7.4 8.6 L10.8 12 L7.4 15.4", LINE)]),
    "Grid": ("Плитка", [
        (RR(4, 4, 7, 7, 2) + " " + RR(13, 13, 7, 7, 2), SOFT),
        (RR(4, 4, 7, 7, 2) + " " + RR(13, 4, 7, 7, 2) + " " + RR(4, 13, 7, 7, 2) + " " + RR(13, 13, 7, 7, 2), LINE)]),
    "List": ("Список", [("M9.5 6.5 H20 M9.5 12 H20 M9.5 17.5 H20", LINE), DOT(5, 6.5, 1.35), DOT(5, 12, 1.35), DOT(5, 17.5, 1.35)]),
    "Rows": ("Подробно", [(RR(3.5, 4.5, 17, 4, 1.5), SOFT), (RR(3.5, 4.5, 17, 4, 1.5) + " M3.5 12 H20.5 M3.5 16 H20.5 M3.5 20 H14", LINE)]),
    "Sort": ("Сортировка", [("M4 6 H13 M4 12 H10 M4 18 H7 M17 4 V20 M13.6 16.6 L17 20 L20.4 16.6", LINE)]),
    "Eye": ("Показать скрытые", [(EYE, SOFT), (EYE + " " + C(12, 12, 3.1), LINE), DOT(12, 12, 1.25)]),
    "EyeOff": ("Скрыть скрытые", [(EYE, SOFT), (EYE + " " + C(12, 12, 3.1) + " M4 4 L20 20", LINE)]),
    "Star": ("Избранное", [(STAR, SOFT), (STAR, LINE)]),
    "Phone": ("Память устройства", [(RR(6, 2.5, 12, 19, 2.6), SOFT), (RR(6, 2.5, 12, 19, 2.6) + " M10.4 18.4 H13.6", LINE)]),
    "SdCard": ("SD-карта", [
        ("M9.2 2.6 H16.9 A2.1 2.1 0 0 1 19 4.7 V19.3 A2.1 2.1 0 0 1 16.9 21.4 H7.1 A2.1 2.1 0 0 1 5 19.3 V6.8 Z", SOFT),
        ("M9.2 2.6 H16.9 A2.1 2.1 0 0 1 19 4.7 V19.3 A2.1 2.1 0 0 1 16.9 21.4 H7.1 A2.1 2.1 0 0 1 5 19.3 V6.8 Z M10 6.2 V9 M13 6.2 V9 M16 6.2 V9", LINE)]),
    "Usb": ("USB", [
        ("M12 2.8 V17 M9.6 5.2 L12 2.8 L14.4 5.2 M12 14.2 L7.6 11.4 V8.8 M12 11.6 L16.4 8.8 V7.2 " + C(12, 19.2, 2.2), LINE),
        (RR(6.3, 6.6, 2.6, 2.6, 0.5), SOLID), (C(16.4, 5.9, 1.35), SOLID)]),
    "Drive": ("Корень устройства", [
        ("M2.5 12.5 H21.5 V17.4 A2.1 2.1 0 0 1 19.4 19.5 H4.6 A2.1 2.1 0 0 1 2.5 17.4 Z", SOFT),
        ("M21.5 12.5 H2.5 M5.7 5.6 L2.5 12.5 V17.4 A2.1 2.1 0 0 0 4.6 19.5 H19.4 A2.1 2.1 0 0 0 21.5 17.4 V12.5 L18.3 5.6 A2.1 2.1 0 0 0 16.4 4.5 H7.6 A2.1 2.1 0 0 0 5.7 5.6 Z", LINE),
        DOT(6.6, 16, 1.1), DOT(10, 16, 1.1)]),
    "Download": ("Загрузки", [
        ("M4.5 14 V18.4 A2.1 2.1 0 0 0 6.6 20.5 H17.4 A2.1 2.1 0 0 0 19.5 18.4 V14 Z", SOFT),
        ("M12 3.5 V14.5 M7.5 10 L12 14.5 L16.5 10 M4.5 14 V18.4 A2.1 2.1 0 0 0 6.6 20.5 H17.4 A2.1 2.1 0 0 0 19.5 18.4 V14", LINE)]),
    "Camera": ("Камера", [
        ("M3.5 8.6 A2.1 2.1 0 0 1 5.6 6.5 H7.8 L9.3 4.5 H14.7 L16.2 6.5 H18.4 A2.1 2.1 0 0 1 20.5 8.6 V17.4 A2.1 2.1 0 0 1 18.4 19.5 H5.6 A2.1 2.1 0 0 1 3.5 17.4 Z", SOFT),
        ("M3.5 8.6 A2.1 2.1 0 0 1 5.6 6.5 H7.8 L9.3 4.5 H14.7 L16.2 6.5 H18.4 A2.1 2.1 0 0 1 20.5 8.6 V17.4 A2.1 2.1 0 0 1 18.4 19.5 H5.6 A2.1 2.1 0 0 1 3.5 17.4 Z " + C(12, 12.8, 3.6), LINE),
        DOT(17.3, 9.6, 0.95)]),
    "Image": ("Изображения", [
        (RR(3.5, 4, 17, 16, 2.6), SOFT),
        (RR(3.5, 4, 17, 16, 2.6) + " M3.8 17.2 L8.9 12.1 A1.4 1.4 0 0 1 10.9 12.1 L15.2 16.4 M13.6 14.8 L15.2 13.2 A1.4 1.4 0 0 1 17.2 13.2 L20.2 16.2", LINE),
        (C(15.4, 8.8, 1.7), SOLID)]),
    "Video": ("Видео", [(RR(3, 5, 18, 14, 3), SOFT), (RR(3, 5, 18, 14, 3), LINE), ("M10 9.2 V14.8 A0.6 0.6 0 0 0 10.9 15.3 L15.4 12.5 A0.6 0.6 0 0 0 15.4 11.5 L10.9 8.7 A0.6 0.6 0 0 0 10 9.2 Z", SOLID)]),
    "Music": ("Аудио", [("M9 17.6 V5.6 L20 3.6 V15.6", LINE), (C(6.4, 17.6, 2.6) + " " + C(17.4, 15.6, 2.6), SOLID)]),
    "Package": ("Приложения", [
        ("M12 3 L19.8 7.4 L12 11.8 L4.2 7.4 Z", SOFT),
        ("M12 3 L19.8 7.4 V16.6 L12 21 L4.2 16.6 V7.4 Z M4.2 7.4 L12 11.8 L19.8 7.4 M12 11.8 V21 M8.1 5.2 L15.9 9.6", LINE)]),
    "Clock": ("Недавние", [(C(12, 12, 9), SOFT), (C(12, 12, 9) + " M12 7.2 V12 L15.4 14", LINE)]),
    "SelectAll": ("Выделить всё", [
        (RR(7.5, 7.5, 9, 9, 1.8), SOFT),
        ("M4 7 V5.4 A1.4 1.4 0 0 1 5.4 4 H7 M11 4 H13 M17 4 H18.6 A1.4 1.4 0 0 1 20 5.4 V7 M20 11 V13 M20 17 V18.6 A1.4 1.4 0 0 1 18.6 20 H17 "
         "M13 20 H11 M7 20 H5.4 A1.4 1.4 0 0 1 4 18.6 V17 M4 13 V11 M9.4 12.2 L11.2 14 L14.8 10.4", LINE)]),
    "Invert": ("Обратить выделение", [("M7 4 L3 8 L7 12 M3 8 H17 M17 12 L21 16 L17 20 M21 16 H7", LINE)]),
    "Settings": ("Настройки", [(gear(12, 12, 9.6, 7.2, 8), SOFT), (gear(12, 12, 9.6, 7.2, 8) + " " + C(12, 12, 3), LINE)]),
    "Chart": ("Анализ", [
        ("M13.5 2.9 A8.6 8.6 0 0 1 21.1 10.5 H13.5 Z", SOFT),
        ("M20.6 14 A8.8 8.8 0 1 1 10 3.4 V14 Z M13.5 2.9 A8.6 8.6 0 0 1 21.1 10.5 H13.5 Z", LINE)]),
    "OpenWith": ("Открыть с помощью", [
        ("M10 6 H6.1 A2.1 2.1 0 0 0 4 8.1 V17.9 A2.1 2.1 0 0 0 6.1 20 H15.9 A2.1 2.1 0 0 0 18 17.9 V14 Z", SOFT),
        ("M14 4 H20 V10 M20 4 L11 13 M18 14 V17.9 A2.1 2.1 0 0 1 15.9 20 H6.1 A2.1 2.1 0 0 1 4 17.9 V8.1 A2.1 2.1 0 0 1 6.1 6 H10", LINE)]),
    "Link": ("Путь", [("M10 13.8 a4.2 4.2 0 0 0 6.3 0.45 L19 11.5 a4.2 4.2 0 0 0 -5.94 -5.94 L11.7 6.9 M14 10.2 a4.2 4.2 0 0 0 -6.3 -0.45 L5 12.5 a4.2 4.2 0 0 0 5.94 5.94 L12.3 17.1", LINE)]),
    "Code": ("Редактор", [("M8 7.2 L3.2 12 L8 16.8 M16 7.2 L20.8 12 L16 16.8 M13.6 4.6 L10.4 19.4", LINE)]),
    "Lock": ("Защищено", [(RR(4.6, 10.4, 14.8, 10.6, 2.4), SOFT), (RR(4.6, 10.4, 14.8, 10.6, 2.4) + " M8 10.4 V7.4 a4 4 0 0 1 8 0 V10.4", LINE), (C(12, 15.4, 1.5), SOLID)]),
    "Shield": ("Shizuku", [(SHIELD, SOFT), (SHIELD + " M8.8 12 L11 14.2 L15.3 9.9", LINE)]),
    "Pin": ("Ярлык", [
        ("M9 4 H15 L14.2 9.4 L17.6 12.6 A1 1 0 0 1 16.9 14.4 H7.1 A1 1 0 0 1 6.4 12.6 L9.8 9.4 Z", SOFT),
        ("M9 4 H15 L14.2 9.4 L17.6 12.6 A1 1 0 0 1 16.9 14.4 H7.1 A1 1 0 0 1 6.4 12.6 L9.8 9.4 Z M12 14.4 V20.6 M7.8 4 H16.2", LINE)]),
    "Server": ("Сеть", [
        (RR(3, 3.5, 18, 7, 2.2) + " " + RR(3, 13.5, 18, 7, 2.2), SOFT),
        (RR(3, 3.5, 18, 7, 2.2) + " " + RR(3, 13.5, 18, 7, 2.2) + " M11.5 7 H17.5 M11.5 17 H17.5", LINE),
        DOT(6.9, 7, 1.15), DOT(6.9, 17, 1.15)]),
    "Radar": ("Найти в сети", [
        (C(12, 12, 8.6), SOFT),
        (C(12, 12, 8.6) + " " + C(12, 12, 4.4) + " M12 12 L18.08 5.92", LINE),
        DOT(12, 12, 1.3), DOT(16.3, 15.5, 1.3)]),
    "Hash": ("Контрольные суммы", [("M5 9 H19 M5 15 H19 M10 4 L8 20 M16 4 L14 20", LINE)]),
    "Locate": ("Показать в папке", [(C(12, 12, 7.2), SOFT), (C(12, 12, 7.2) + " M12 2.5 V4.8 M12 19.2 V21.5 M2.5 12 H4.8 M19.2 12 H21.5", LINE), (C(12, 12, 2.6), SOLID)]),
    "Text": ("Текст", [("M4.5 7.2 V5 H19.5 V7.2 M12 5 V19 M9 19 H15", LINE)]),
    "Wrap": ("Перенос строк", [("M4 6 H20 M4 12 H16.6 a3.2 3.2 0 0 1 0 6.4 H12.6 M14.6 16.4 L12.6 18.4 L14.6 20.4 M4 18.4 H9", LINE)]),
    "Save": ("Сохранить", [
        ("M5.1 3.5 H15.6 L20.5 8.4 V18.9 A1.6 1.6 0 0 1 18.9 20.5 H5.1 A1.6 1.6 0 0 1 3.5 18.9 V5.1 A1.6 1.6 0 0 1 5.1 3.5 Z", SOFT),
        ("M5.1 3.5 H15.6 L20.5 8.4 V18.9 A1.6 1.6 0 0 1 18.9 20.5 H5.1 A1.6 1.6 0 0 1 3.5 18.9 V5.1 A1.6 1.6 0 0 1 5.1 3.5 Z M7.6 3.5 V7.6 H14.4 V3.5 M7.6 20.5 V14.6 A1 1 0 0 1 8.6 13.6 H15.4 A1 1 0 0 1 16.4 14.6 V20.5", LINE)]),
    "Keyboard": ("Клавиши", [
        (RR(2.8, 5.8, 18.4, 12.4, 2.4), SOFT),
        (RR(2.8, 5.8, 18.4, 12.4, 2.4) + " M9.4 14.4 H14.6", LINE),
        DOT(6.6, 9.8, 0.95), DOT(10.2, 9.8, 0.95), DOT(13.8, 9.8, 0.95), DOT(17.4, 9.8, 0.95), DOT(6.6, 14.4, 0.95), DOT(17.4, 14.4, 0.95)]),
    # Новые
    "Sun": ("Светлая тема", [
        (C(12, 12, 4.3), SOFT),
        (C(12, 12, 4.3) + " M12 2.6 V4.4 M12 19.6 V21.4 M2.6 12 H4.4 M19.6 12 H21.4 M5.35 5.35 L6.62 6.62 M17.38 17.38 L18.65 18.65 "
         "M5.35 18.65 L6.62 17.38 M17.38 6.62 L18.65 5.35", LINE)]),
    "Moon": ("Тёмная тема", [
        ("M20.6 14.6 A8.6 8.6 0 1 1 9.4 3.4 A6.8 6.8 0 0 0 20.6 14.6 Z", SOFT),
        ("M20.6 14.6 A8.6 8.6 0 1 1 9.4 3.4 A6.8 6.8 0 0 0 20.6 14.6 Z", LINE),
        (sparkle(17.4, 5.2, 1.9), SOLID)]),
    "Play": ("Воспроизвести", [("M8.2 5.6 V18.4 A1 1 0 0 0 9.7 19.26 L19.9 12.86 A1 1 0 0 0 19.9 11.14 L9.7 4.74 A1 1 0 0 0 8.2 5.6 Z", SOLID)]),
    "SkipNext": ("Следующий", [
        ("M5.6 6.3 V17.7 A1 1 0 0 0 7.1 18.56 L15.5 13.3 A1.5 1.5 0 0 0 15.5 10.7 L7.1 5.44 A1 1 0 0 0 5.6 6.3 Z", SOLID),
        ("M18.6 5.6 V18.4", LINE)]),
    "SkipPrev": ("Предыдущий", [
        ("M18.4 6.3 V17.7 A1 1 0 0 1 16.9 18.56 L8.5 13.3 A1.5 1.5 0 0 1 8.5 10.7 L16.9 5.44 A1 1 0 0 1 18.4 6.3 Z", SOLID),
        ("M5.4 5.6 V18.4", LINE)]),
    "Pause": ("Пауза", [(RR(6, 4.8, 4.2, 14.4, 1.5) + " " + RR(13.8, 4.8, 4.2, 14.4, 1.5), SOFT), (RR(6, 4.8, 4.2, 14.4, 1.5) + " " + RR(13.8, 4.8, 4.2, 14.4, 1.5), LINE)]),
    "Sparkles": ("Искры", [(sparkle(10, 13, 7.2), SOFT), (sparkle(10, 13, 7.2), LINE), (sparkle(18, 5.4, 2.6), SOLID), (sparkle(18.6, 17.8, 1.7), SOLID)]),
    "Palette": ("Оформление", [
        ("M12 3 A9 9 0 0 0 12 21 A2 2 0 0 0 13.6 17.8 A2 2 0 0 1 15.2 14.6 H17.6 A3.4 3.4 0 0 0 21 11.2 C21 6.6 17 3 12 3 Z", SOFT),
        ("M12 3 A9 9 0 0 0 12 21 A2 2 0 0 0 13.6 17.8 A2 2 0 0 1 15.2 14.6 H17.6 A3.4 3.4 0 0 0 21 11.2 C21 6.6 17 3 12 3 Z", LINE),
        DOT(7.6, 11.4, 1.35), DOT(10.2, 7.4, 1.35), DOT(14.8, 7.4, 1.35), DOT(17.4, 10.8, 1.35)]),
}


def kotlin():
    out = ['package app.glassfm.core.designsystem', '',
           'import androidx.compose.ui.graphics.Color',
           'import androidx.compose.ui.graphics.SolidColor',
           'import androidx.compose.ui.graphics.StrokeCap',
           'import androidx.compose.ui.graphics.StrokeJoin',
           'import androidx.compose.ui.graphics.vector.ImageVector',
           'import androidx.compose.ui.graphics.vector.addPathNodes',
           'import androidx.compose.ui.unit.dp', '',
           '/*',
           ' * Значки Glass FM: двухтоновые — линия 1.75 со скруглёнными концами и мягкая заливка',
           f' * главной формы ({int(SOFT_ALPHA * 100)}% того же цвета); мелкие детали — сплошные. 24×24.',
           ' * Сгенерировано из tools/icons/icons.py (там же SVG-лист) — правьте там.',
           ' */', '',
           'private const val LINE = 0',
           'private const val SOLID = 1',
           'private const val SOFT = 2', '',
           'private fun icon(name: String, vararg parts: Pair<String, Int>): ImageVector {',
           '    val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)',
           '    for ((d, kind) in parts) {',
           '        when (kind) {',
           '            SOLID -> b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))',
           f'            SOFT -> b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black), fillAlpha = {SOFT_ALPHA}f)',
           '            else -> b.addPath(',
           '                pathData = addPathNodes(d),',
           '                stroke = SolidColor(Color.Black),',
           f'                strokeLineWidth = {STROKE}f,',
           '                strokeLineCap = StrokeCap.Round,',
           '                strokeLineJoin = StrokeJoin.Round,',
           '            )',
           '        }',
           '    }',
           '    return b.build()',
           '}', '',
           'object GlassIcons {']
    kinds = {LINE: "LINE", SOLID: "SOLID", SOFT: "SOFT"}
    for name, (desc, parts) in ICONS.items():
        args = ", ".join(f'"{p}" to {kinds[k]}' for p, k in parts)
        out.append(f'    /** {desc}. */')
        out.append(f'    val {name}: ImageVector by lazy {{ icon("{name}", {args}) }}')
    out.append('}')
    return "\n".join(out) + "\n"


def svg():
    cols = 8
    cell = 72
    rows = (len(ICONS) + cols - 1) // cols
    parts = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{cols * cell}" height="{rows * (cell + 18)}" viewBox="0 0 {cols * cell} {rows * (cell + 18)}">',
             '<rect width="100%" height="100%" fill="#ffffff"/>']
    for i, (name, (desc, paths)) in enumerate(ICONS.items()):
        x = (i % cols) * cell + 12
        y = (i // cols) * (cell + 18) + 6
        parts.append(f'<g transform="translate({x},{y}) scale(2)">')
        parts.append('<rect x="0" y="0" width="24" height="24" fill="#eef2f8"/>')
        for d, kind in paths:
            if kind == SOLID:
                parts.append(f'<path d="{d}" fill="#171c22"/>')
            elif kind == SOFT:
                parts.append(f'<path d="{d}" fill="#171c22" fill-opacity="{SOFT_ALPHA}"/>')
            else:
                parts.append(f'<path d="{d}" fill="none" stroke="#171c22" stroke-width="{STROKE}" stroke-linecap="round" stroke-linejoin="round"/>')
        parts.append('</g>')
        parts.append(f'<text x="{x + 24}" y="{y + 64}" font-family="DejaVu Sans" font-size="10" text-anchor="middle" fill="#434a54">{name}</text>')
    parts.append('</svg>')
    return "\n".join(parts)


if __name__ == "__main__":
    import sys
    import os
    open(sys.argv[1], "w").write(kotlin())
    open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "icons.svg"), "w").write(svg())
