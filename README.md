# BST DLSS — NVIDIA RTX 20xx–50xx Hardware Upscaler (Forge 1.18.2 – 26.3+)

[![Build and Verify Native & Mod Artifacts](https://github.com/NeoNesh/bst-dlss/actions/workflows/build.yml/badge.svg)](https://github.com/NeoNesh/bst-dlss/actions/workflows/build.yml)
[![Modrinth](https://img.shields.io/badge/Modrinth-BST%20DLSS-00AF5C?logo=modrinth&logoColor=white)](https://modrinth.com/mod/bst-dlss)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

**BST DLSS** — автономный клиентский мод для **Minecraft Forge (`1.18.2` — `26.3+`)** без сторонних зависимостей, активирующий настоящий аппаратный **NVIDIA DLSS Super Resolution** и **DLAA** на тензорных ядрах видеокарт **GeForce RTX 20xx (Turing)**, **RTX 30xx (Ampere)**, **RTX 40xx (Ada Lovelace)** и **RTX 50xx (Blackwell)**.

---

## Ключевые особенности (v1.2.0)

1. **Аппаратный NVIDIA NGX DLSS через `WGL_NV_DX_interop2`:**
   - Нативный C++ JNI-мост `bst_dlss_native.dll` создаёт устройство Direct3D 11 на видеокарте RTX и связывает текстуры OpenGL с видеопамятью D3D11 напрямую без копирования через CPU.
   - Динамически подключает системный драйвер `_nvngx.dll` и OTA-модели DLSS с ПК пользователя без распространения проприетарных файлов NVIDIA.
2. **Crystal Horizon — чёткость вдалеке без замыливания:**
   - Точная 4×4 3D-репроекция (`Matrix4` Clip-to-Prev-Clip) включая вращательную репроекцию для горизонта и неба.
   - Автоматический отрицательный `GL_TEXTURE_LOD_BIAS` и до 16× анизотропной фильтрации исключительно на мипмап-атласах мира (без искажения шрифтов и GUI).
   - 5-Tap Catmull-Rom EASU с YCoCg variance clipping + глубинно-адаптивный RCAS без белых ореолов.
   - Интегрированный 2D GUI, рука от первого лица, прицел и HUD всегда рендерятся в **100% родном разрешении**.
3. **Совместимость с модами и защита при конфликтах:**
   - Полная совместимость с контент-модами (`Create`, `Mekanism`, `JEI`, миникарты, модовые измерения) за счёт строгих проверок владельца FBO и полного сохранения/восстановления стейта OpenGL.
   - При запуске предупреждает об установленных сторонних модах оптимизации/шейдерах и безопасно адаптируется при совместном запуске на риск пользователя.
4. **Fast Boot & Автопроверка обновлений:**
   - Фоновый прогрев драйвера NGX, оптимизация старта, асинхронная проверка свежих релизов на Modrinth.

---

## Горячие клавиши в игре

| Клавиша | Действие |
|---|---|
| **`F8`** | Открыть / закрыть интерактивную панель управления **BST DLSS RTX Control Panel** |
| **`F9`** | Переключить режим качества DLSS (`Off` → `Hyper` → `Ultra Perf` → `Perf` → `Balanced` → `Quality` → `Ultra Quality` → `DLAA`) |
| **`F10`** | Показать / скрыть оверлей телеметрии RTX |

---

## Сборка из исходного кода

### 1. Сборка нативного C++ DLL (`bst_dlss_native.dll`)
```bat
call "C:\Program Files\Microsoft Visual Studio\2022\Community\VC\Auxiliary\Build\vcvars64.bat"
cl /O2 /LD /EHsc /W3 /DNDEBUG /DWIN32_LEAN_AND_MEAN /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32" native\src\bst_dlss_native.cpp /link /DLL /MACHINE:X64 /OUT:src\main\resources\natives\win64\bst_dlss_native.dll opengl32.lib d3d11.lib dxgi.lib advapi32.lib user32.lib gdi32.lib version.lib
```

### 2. Тесты и сборка Forge JAR
```bat
gradlew.bat clean test build
```
Итоговый файл мода создаётся по пути:
`build/libs/bst-dlss-forge-1.2.0-mc1.18.2-26.3.jar`
