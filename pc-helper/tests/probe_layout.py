import os, sys, time
HERE=os.path.dirname(os.path.abspath(__file__)); sys.path.insert(0,HERE); sys.path.insert(0,os.path.dirname(HERE))
import fixtures, app as appmod
out="/workspace/work/naver-blog-pc-helper/_shots"
os.makedirs(out,exist_ok=True)
p=os.path.join(out,"_p.docx"); fixtures.make_full_docx(p)
a=appmod.App(); a.geometry("780x660+0+0")
for _ in range(20): a.update(); time.sleep(0.02)
a.load_file(p)
for _ in range(20): a.update(); time.sleep(0.02)
print("window", a.winfo_width(), a.winfo_height(), "req", a.winfo_reqwidth(), a.winfo_reqheight())
for name,w in [("drop",a.drop),("file_label",a.file_label),("preview",a.preview),("title_entry",a.title_entry),("body_btn",a.body_btn)]:
    print(f"{name}: h={w.winfo_height()} req={w.winfo_reqheight()} y={w.winfo_rooty()-a.winfo_rooty()}")
print("preview font lines:", a.preview.winfo_height())
a.destroy()
