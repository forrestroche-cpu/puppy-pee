# Puppy Potty Tracker (Android APK)

## How to Build Your APK in the Cloud (0 MB on Your Laptop)
1. **Unzip** this folder on your computer.
2. **Add your dog photo:**
   - Open `app/src/main/res/drawable/`
   - Delete `puppy_logo.xml` and paste your dog image renamed as **`puppy_logo.png`** (or `.jpg`/`.webp`).
   - *(Note: The app icon `ic_launcher` automatically uses `puppy_logo` too!)*
3. **Upload to GitHub in your browser:**
   - Go to [github.com](https://github.com) and create a new repository.
   - Click **uploading an existing file** and drag all the files/folders inside `PuppyPottyTracker` into your browser, then click **Commit changes**.
4. **Download your APK:**
   - Click the **Actions** tab at the top of your GitHub repository.
   - Wait ~3 minutes for the **Build Android APK** workflow to finish with a green checkmark.
   - Click the completed workflow run and download **`PuppyPotty-APK`** at the bottom.
   - Unzip it to get `app-debug.apk`, send it to your Android phone, and tap to install!
