"""Run real installed-app visual checks; always restore device display preferences."""
import argparse, json, pathlib, subprocess, time, shutil, struct
p = argparse.ArgumentParser()
p.add_argument('--adb', default=shutil.which('adb') or 'adb')
p.add_argument('--serial', default='emulator-5554')
p.add_argument('--output')
p.add_argument('--configuration', help='Run one matrix entry, for example 360-dark-font2')
scenario = p.add_mutually_exclusive_group()
scenario.add_argument('--pantry', action='store_true', help='Exercise ingredient input, recommendations and expanded lists')
scenario.add_argument('--journeys', action='store_true', help='Exercise cooking resumption, other timers, journal filtering and unsaved edits')
a = p.parse_args()
if a.journeys:
 test = 'StudioVisualRegressionTest#resumeCookFindAReflectionAndLeaveWithChanges'
 argument = 'journeyName'
 prefix = 'journey'
 chapters = ['resume','other-timer','dish-filter','journal-results','leave']
elif a.pantry:
 test = 'PantryUiRegressionTest#pasteExpandChangeGroupAndReturnFromDetail'
 argument = 'pantryShot'
 prefix = 'pantry'
 chapters = ['input', 'ready', 'expanded']
else:
 test = 'StudioVisualRegressionTest#visualChaptersAndSharePreviewRemainUsable'
 argument = 'visualName'
 prefix = 'studio'
 chapters = ['library','detail','preparation','editor','cooking','inspiration','journal','entry','share','profile','settings']
out=pathlib.Path(a.output or ('shots/journeys' if a.journeys else 'shots/pantry' if a.pantry else 'shots/v2/matrix'));out.mkdir(parents=True,exist_ok=True)
base=[a.adb,'-s',a.serial]
def adb(*args,**kw):return subprocess.run(base+list(args),capture_output=True,**kw)
def text(*args):
 r=adb(*args);r.check_returncode();return r.stdout.decode('utf-8',errors='replace').strip()
size=text('shell','wm','size');density=text('shell','wm','density');font=text('shell','settings','get','system','font_scale')
results=[]
previous = {}
if a.configuration and (out/'results.json').exists():
 previous = {row['configuration']: row for row in json.loads((out/'results.json').read_text(encoding='utf-8'))}
matrix_names = [str(w)+'-'+theme+'-font'+str(scale) for w,scale in ((360,1),(412,1),(840,1),(360,2)) for theme in ('light','dark')]
if a.configuration and a.configuration not in matrix_names:
 p.error('Unknown configuration')
try:
 for width,height,scale in [(360,720,1),(412,824,1),(840,600,1),(360,720,2)]:
  for theme in ['light','dark']:
   name=str(width)+'-'+theme+'-font'+str(scale)
   if a.configuration and name != a.configuration:
    continue
   # Keep the wide window inside the API 26 emulator physical-width override limit.
   pixels_per_dp = 1.5 if width >= 840 else 3
   density_dpi = int(160*pixels_per_dp)
   text('shell','wm','size',f'{int(width*pixels_per_dp)}x{int(height*pixels_per_dp)}');text('shell','wm','density',str(density_dpi));text('shell','settings','put','system','font_scale',str(scale))
   assert int(text('shell','wm','density').splitlines()[-1].split(':')[-1]) == density_dpi
   time.sleep(1)
   r=adb('shell','am','instrument','-w','-e','class','com.ezmenu.app.'+test,'-e','theme',theme,'-e',argument,name,'com.ezmenu.app.test/androidx.test.runner.AndroidJUnitRunner',timeout=180)
   log=r.stdout.decode('utf-8',errors='replace');(out/(name+'.txt')).write_text(log,encoding='utf-8')
   ok=r.returncode==0 and 'OK (1 test)' in log
   missing=[]
   wrong_size={}
   if ok:
    for chapter in chapters:
     shot=adb('exec-out','run-as','com.ezmenu.app','cat',f'cache/{prefix}-{name}-{chapter}.png')
     if shot.returncode==0 and shot.stdout.startswith(b'\x89PNG'):
      image_width,image_height=struct.unpack('>II',shot.stdout[16:24])
      expected_widths={width*pixels_per_dp}
      if a.journeys and chapter in ('dish-filter','leave'):
       # System screenshots include dialog windows and can use the physical panel size.
       expected_widths.add(int(size.splitlines()[0].split(':')[-1].strip().split('x')[0]))
      if image_width not in expected_widths:
       wrong_size[chapter]=[image_width,image_height]
      (out/(name+'-'+chapter+'.png')).write_bytes(shot.stdout)
     else:
      missing.append(chapter)
   ok=ok and not missing and not wrong_size
   results.append({'configuration':name,'passed':ok,'missingScreenshots':missing,'unexpectedDimensions':wrong_size});print(name,ok,flush=True)
   if not ok:print(log,flush=True)
finally:
 oldsize=size.split('Override size: ')[-1] if 'Override size:' in size else 'reset'
 olddensity=density.split('Override density: ')[-1] if 'Override density:' in density else 'reset'
 text('shell','wm','size',oldsize);text('shell','wm','density',olddensity)
 if font in ['null','']:text('shell','settings','delete','system','font_scale')
 else:text('shell','settings','put','system','font_scale',font)
 checked = dict(previous)
 checked.update({row['configuration']: row for row in results})
 (out/'results.json').write_text(json.dumps([checked[k] for k in matrix_names if k in checked],ensure_ascii=False,indent=2),encoding='utf-8')
if not all(x['passed'] for x in results):raise SystemExit(1)
