"""Накладывает TurboLauncher на исходники Amethyst. Если движок изменился, останавливается с понятной ошибкой."""
import pathlib, shutil, sys

ours = pathlib.Path(__file__).resolve().parent.parent / 'app-overlay'
app = pathlib.Path(sys.argv[1]).resolve() / 'app_pojavlauncher'
main = app / 'src/main'
engine = main / 'java/net/kdt/pojavlaunch'


def patch(path, *changes):
    text = path.read_text(encoding='utf-8')
    for old, new in changes:
        if text.count(old) != 1:
            sys.exit(f'{path.name}: место для вставки найдено {text.count(old)} раз вместо одного:\n{old}')
        text = text.replace(old, new)
    path.write_text(text, encoding='utf-8')


gradle = app / 'build.gradle'
text = gradle.read_text(encoding='utf-8')
if 'turbolauncher' in text:
    sys.exit('TurboLauncher уже наложен на эти исходники')
gradle.write_text(text.replace('org.angelauramc.amethyst', 'dev.turbolauncher'), encoding='utf-8')
patch(
    gradle,
    ('resValue "string", "app_name", "Amethyst (Debug)"', 'resValue "string", "app_name", "TurboLauncher"'),
    ('resValue "string", "app_short_name", "Amethyst (Debug)"', 'resValue "string", "app_short_name", "TurboLauncher"'),
    ('minSdkVersion 21', 'minSdkVersion 26'),
    ("    implementation 'org.tukaani:xz:1.8'\n", """    implementation 'org.tukaani:xz:1.8'
    implementation 'org.jetbrains.kotlin:kotlin-stdlib:2.3.10'
    implementation 'org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2'
    implementation 'org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0'
"""),
)
patch(
    engine / 'LauncherActivity.java',
    ('        mProgressLayout.observe(ProgressLayout.DOWNLOAD_VERSION_LIST);\n    }\n',
     '''        mProgressLayout.observe(ProgressLayout.DOWNLOAD_VERSION_LIST);
        dev.turbolauncher.app.TurboUi.attach(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @androidx.annotation.Nullable android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        dev.turbolauncher.app.TurboUi.activityResult(this, requestCode, resultCode, data);
    }
'''),
    ('        mInstallTracker.attach();\n', '        mInstallTracker.attach();\n        dev.turbolauncher.app.TurboUi.resumed(this);\n'),
    ('    protected void onDestroy() {\n        super.onDestroy();\n',
     '    protected void onDestroy() {\n        super.onDestroy();\n        dev.turbolauncher.app.TurboUi.destroyed(this);\n'),
    ('    public void onBackPressed() {\n', '    public void onBackPressed() {\n        if (dev.turbolauncher.app.TurboUi.backPressed(this)) return;\n'),
)
patch(
    engine / 'MainActivity.java',
    ('        mControlLayout.toggleControlVisible();\n',
     '        mControlLayout.toggleControlVisible();\n'
     '        if (dev.turbolauncher.app.TurboGame.attach(this, mControlLayout)) mDrawerPullButton.setVisibility(View.GONE);\n'),
)

shutil.copytree(ours / 'java', main / 'java', dirs_exist_ok=True)
shutil.copytree(ours / 'assets', main / 'assets', dirs_exist_ok=True)
shutil.copytree(ours / 'res', main / 'res', dirs_exist_ok=True)
shutil.copytree(ours / 'libs', app / 'libs', dirs_exist_ok=True)
print('TurboLauncher наложен на движок')
