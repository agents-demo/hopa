# Android in the Wild (AitW) — Prompts by Application

All natural-language prompts (goal instructions) of the
[Android in the Wild](https://github.com/google-research/google-research/tree/master/android_in_the_wild) dataset,
grouped by Android application. **Website / web-content prompts are excluded** (only prompts tied to
real Android apps are listed).

Each prompt is listed once per application, with the number of episodes that use it.

## Overview

| Dataset | Unique prompts (official) | Listed here | Excluded (website prompts) | Apps |
| --- | ---: | ---: | ---: | ---: |
| GoogleApps | 306 | 275 | 31 | 55 |
| Install | 688 | 670 | 18 | 92 |
| General | 545 | 134 | 411 | 16 |
| Single | 15,366 | 87 | 15,279 | 12 |
| WebShopping | 13,473 | 0 | 13,473 | — |
| **Total** | **30,378** | **1,166** | **29,212** | **—** |

## How this list was produced

1. **Retrieval** — following the code published in the official Colab demo (`demo.ipynb`), the
   prompts were read from the `goal_info` field of the dataset records (the official data is stored
   as TFRecords on `gs://gresearch/android-in-the-wild/`). To avoid downloading the ~1 TB of raw
   TFRecords, the same records were read from a Hugging Face mirror of the official data
   ([KMK040412/aitw-processed-labeled-full](https://huggingface.co/datasets/KMK040412/aitw-processed-labeled-full),
   `app_index/aitw_app_index.parquet`), which carries `goal_info` together with the app package and
   activity of every step.
2. **Validation** — the number of unique prompts extracted per dataset matches the official
   README exactly: GoogleApps 306, Install 688, WebShopping 13,473, General 545, Single 15,366.
3. **Filtering** — prompts that are website tasks (visit a domain, web search, news/weather Q&A,
   web shopping, …) were excluded; the whole WebShopping dataset was excluded as well. Kept prompts
   were grouped by the Android application they target (app named in the instruction, otherwise the
   app where the task is performed).

Prompt spellings are preserved verbatim from the dataset (including case and punctuation variants).

# GoogleApps — 275 prompts across 55 apps

High-level tasks involving Google applications (Gmail, Chrome, Settings, Maps, Calendar, …).

## Settings (65 prompts)

- Turn off the flashlight *(3,108 episodes)*
- Go to wifi settings *(3,081 episodes)*
- Open privacy settings *(3,077 episodes)*
- Open location settings *(3,070 episodes)*
- turn on wifi *(3,070 episodes)*
- turn off airplane mode *(3,069 episodes)*
- Go to privacy settings *(3,058 episodes)*
- Go to sound settings *(3,057 episodes)*
- Go to settings *(3,036 episodes)*
- Open settings *(3,034 episodes)*
- Open sound settings *(3,017 episodes)*
- Open Android settings *(3,007 episodes)*
- Turn on the flashlight *(3,003 episodes)*
- Open battery settings *(3,002 episodes)*
- Go to battery settings *(2,998 episodes)*
- turn off wifi *(2,995 episodes)*
- Toggle the flashlight *(2,992 episodes)*
- Open wifi settings *(2,987 episodes)*
- Go to display settings *(2,982 episodes)*
- Open network settings *(2,982 episodes)*
- Go to accessibility settings *(2,979 episodes)*
- Go to network settings *(2,976 episodes)*
- turn on sleep mode *(2,975 episodes)*
- Open notification settings *(2,974 episodes)*
- check battery use *(2,969 episodes)*
- turn off location *(2,966 episodes)*
- turn on airplane mode *(2,964 episodes)*
- check storage *(2,962 episodes)*
- Open display settings *(2,958 episodes)*
- turn notification dots on *(2,957 episodes)*
- turn off sleep mode *(2,947 episodes)*
- Go to notification settings *(2,946 episodes)*
- Go to Android settings *(2,937 episodes)*
- Go to internet settings *(2,934 episodes)*
- Go to location settings *(2,931 episodes)*
- toggle sleep mode *(2,926 episodes)*
- Open accessibility settings *(2,920 episodes)*
- toggle wifi *(2,917 episodes)*
- Open internet settings *(2,913 episodes)*
- open wifi settings *(2,913 episodes)*
- Set the phone to "Do not disturb". *(2,904 episodes)*
- change text size in settings app *(2,903 episodes)*
- toggle airplane mode *(2,886 episodes)*
- turn on improve location accuracy *(2,886 episodes)*
- turn off improve location accuracy *(2,885 episodes)*
- check data usage *(2,884 episodes)*
- check android version *(2,882 episodes)*
- check out phone information *(2,872 episodes)*
- toggle notification dots *(2,865 episodes)*
- toggle show notifications on the lock screen *(2,864 episodes)*
- turn on showing notifications on the lock screen *(2,856 episodes)*
- show emergency info *(2,826 episodes)*
- open the mobile data screen to see how much data has been used *(2,818 episodes)*
- turn notification dots off *(2,814 episodes)*
- find which apps use the phone's location *(2,812 episodes)*
- stop showing notifications on the lock screen *(2,808 episodes)*
- turn on location history *(2,790 episodes)*
- toggle improve location accuracy *(2,788 episodes)*
- check google app version *(2,783 episodes)*
- turn on bluetooth scan *(2,752 episodes)*
- change notifications settings *(2,746 episodes)*
- turn off location history *(2,724 episodes)*
- turn off picture-in-picture *(2,666 episodes)*
- toggle location history *(2,592 episodes)*
- delete location history *(2,320 episodes)*

## Gmail (53 prompts)

- all mails in gmail *(2,990 episodes)*
- snooze an email in the gmail app *(2,958 episodes)*
- star an email in the gmail app *(2,946 episodes)*
- empty trash in the gmail app *(2,920 episodes)*
- turn on priority inbox in the gmail app *(2,888 episodes)*
- toggle priority inbox in the gmail app *(2,886 episodes)*
- turn off priority inbox in the gmail app *(2,885 episodes)*
- delete the emails in spam in the gmail app *(2,868 episodes)*
- turn on notifications settings in the gmail app *(2,868 episodes)*
- find snoozed emails in the gmail app *(2,851 episodes)*
- turn smart compose on in the gmail app *(2,838 episodes)*
- delete a single message in the gmail app *(2,836 episodes)*
- turn vacation reply on in the gmail app *(2,834 episodes)*
- turn off smart reply in the gmail app *(2,805 episodes)*
- move a message to another label in the gmail app *(2,803 episodes)*
- choose inbox layout in the gmail app *(2,802 episodes)*
- toggle notifications settings in the gmail app *(2,790 episodes)*
- remove spam from my inbox in the gmail app *(2,788 episodes)*
- add a label to a message in the gmail app *(2,787 episodes)*
- search for starred emails in the gmail app *(2,766 episodes)*
- turn off notifications settings in the gmail app *(2,765 episodes)*
- change notification settings in the gmail app *(2,757 episodes)*
- move an email to a new category in the gmail app *(2,725 episodes)*
- make emails show in primary in the gmail app *(2,629 episodes)*
- Create a new label 'do not share' in Gmail *(2 episodes)*
- Apply the label 'do not share' to all emails from 'tau.ajaybrennan.1654798856750@gmail.com' *(1 episode)*
- Create a new label 'friends' in Gmail *(1 episode)*
- Delete all emails from tau.franklinbren.1654798856749@gmail.com *(1 episode)*
- Delete the most recent email from tau.karenbrennan.1654798856749@gmail.com *(1 episode)*
- Delete the most recent email from tau.mosasaurusbr.1654798856748@gmail.com *(1 episode)*
- Delete the most recent email in my inbox *(1 episode)*
- Find the most recent email from 'tau.peterbrennan.1654798856749@gmail.com' *(1 episode)*
- Forward the most recent email from tau.johnbrennan.1654798856748@gmail.com to: tau.tyrannosaubr.1654798856749@gmail.com. *(1 episode)*
- Forward the most recent email from tau.maisiebrenna.1654798856750@gmail.com to: tau.owenbrennan.1654798856750@gmail.com	. *(1 episode)*
- Forward the most recent email from tau.zachbrennan.1654798856748@gmail.com to: tau.kellybrennan.1654798856748@gmail.com. *(1 episode)*
- Mark as unread the last email from tau.vivianbrenna.1654798856750@gmail.com *(1 episode)*
- Mute all emails from tau.pachycephabr.1654798856749@gmail.com	 *(1 episode)*
- Open the most recent email and forward to: 'tau.amandabrenna.1654798856750@gmail.com'. *(1 episode)*
- Open the most recent email and forward to: 'tau.kellybrennan.1654798856748@gmail.com'. *(1 episode)*
- Open the most recent email and forward to: 'tau.rolandbrenna.1654798856749@gmail.com'. *(1 episode)*
- Open the most recent email and forward to: 'tau.tyrannosaubr.1654798856749@gmail.com'. *(1 episode)*
- Open the most recent email from 'tau.brachiosaubr.1654798856750@gmail.com' *(1 episode)*
- Reach out to 'tau.irisbrennan.1654798856749@gmail.com', CC: 'tau.maisiebrenna.1654798856750@gmail.com' with subject: 'Test email' and body: 'I think we need to talk.' *(1 episode)*
- Reply to the last email I received with 'Charles ate the clouds like cotton candy.' *(1 episode)*
- Reply to the last email I received with 'Honestly, I didn't care much for the first season, so I didn't bother with the second.' *(1 episode)*
- Reply to the last email I received with 'I used to have a handle on life, but then it broke.' and CC tau.benjaminbren.1654798856749@gmail.com *(1 episode)*
- Reply to the last email I received with 'Most people are shocked when they find out how bad I am as an electrician.' and CC tau.cooperbrenna.1654798856748@gmail.com *(1 episode)*
- Reply to the most recent email I received with 'I like this one a lot!' and CC tau.vivianbrenna.1654798856750@gmail.com *(1 episode)*
- Search for all emails from 'tau.maisiebrenna.1654798856750@gmail.com' *(1 episode)*
- Search for all emails from 'tau.parasaurolbr.1654798856750@gmail.com' *(1 episode)*
- Send an email to 'tau.franklinbren.1654798856749@gmail.com', 'tau.doctorbrenna.1654798856749@gmail.com', 'tau.cooperbrenna.1654798856748@gmail.com' with subject: 'What is going on?' and body: 'Although it wasn't a pot of gold, Nancy was still enthralled at what she found at the end of the rainbow.' *(1 episode)*
- Star the last email from tau.udeskybrenna.1654798856749@gmail.com *(1 episode)*
- Write an email to 'tau.franklinbren.1654798856749@gmail.com', CC: 'tau.pachycephabr.1654798856749@gmail.com	' with subject: 'For your eyes only' and body: 'So many words yet so little time.' *(1 episode)*

## Chrome (32 prompts)

- Open Chrome and go to settings *(4,621 episodes)*
- open a bookmark in the chrome app *(4,414 episodes)*
- open a new tab in the chrome app *(3,101 episodes)*
- see tabs open on other devices in the chrome app *(2,951 episodes)*
- Open Google Chrome and open the bookmarks view *(2,930 episodes)*
- Open Chrome and go to the settings page *(2,925 episodes)*
- turn on translation in the chrome app *(2,918 episodes)*
- turn on javascript in the chrome app *(2,911 episodes)*
- open chrome privacy settings *(2,908 episodes)*
- set default search engine in the chrome app *(2,902 episodes)*
- delete browsing data in the chrome app *(2,899 episodes)*
- turn pop-ups on in chrome *(2,897 episodes)*
- allow cookies in the chrome app *(2,890 episodes)*
- refresh tabs in the chrome app *(2,885 episodes)*
- turn pop-ups off in chrome *(2,882 episodes)*
- turn off javascript in the chrome app *(2,880 episodes)*
- toggle translation in the chrome app *(2,856 episodes)*
- manage bookmarks in the chrome app *(2,854 episodes)*
- open sync settings in chrome *(2,853 episodes)*
- toggle pop-ups in chrome *(2,851 episodes)*
- clear history in the chrome app *(2,850 episodes)*
- toggle data saver in the chrome app *(2,832 episodes)*
- toggle javascript in the chrome app *(2,829 episodes)*
- turn off data saver in the chrome app *(2,795 episodes)*
- turn on data saver in the chrome app *(2,795 episodes)*
- open chrome and create a bookmark for the current page *(2,791 episodes)*
- read, delete, or share a saved page in the chrome app *(2,781 episodes)*
- turn off translation in the chrome app *(2,773 episodes)*
- see sites visited before in the chrome app *(2,766 episodes)*
- allow notifications from all sites in the chrome app *(2,682 episodes)*
- clear all cookies in the chrome app *(2,622 episodes)*
- change your default location settings in chrome *(2,569 episodes)*

## Google Calendar (15 prompts)

- Open calendar and show me the second week of next month *(2,964 episodes)*
- Open the calendar app, open the side menu, and click the "Day" option *(2,946 episodes)*
- Open calendar and show me the fourth week of next month *(2,940 episodes)*
- Open calendar and show me the first week of next month *(2,855 episodes)*
- Do I have any events today? *(2,825 episodes)*
- Open calendar and show me the third week of next month *(2,819 episodes)*
- What's on my calendar tomorrow? *(2,812 episodes)*
- Do I have any events this weekend? *(2,809 episodes)*
- What's on my calendar today? *(2,807 episodes)*
- Go to calendar. Show me events next week *(2,799 episodes)*
- Do I have any events tomorrow? *(2,747 episodes)*
- When is my next appointment? *(2,715 episodes)*
- When is my next meeting? *(2,667 episodes)*
- Open the calendar and show me this week's events? *(1,924 episodes)*
- Open the calendar and show me this week's events *(848 episodes)*

## Google Maps (15 prompts)

- Open maps *(3,169 episodes)*
- Open Google Maps *(3,047 episodes)*
- Open the map *(3,036 episodes)*
- Go to Maps *(2,980 episodes)*
- Go to Google maps *(2,968 episodes)*
- Open Maps and search for coffee *(2,924 episodes)*
- Search for Italian restaurants on Maps *(2,911 episodes)*
- Open Google Maps and go to "Timeline" *(2,903 episodes)*
- Search for pizza restaurants on Maps *(2,898 episodes)*
- Search for Mexican restaurants on Maps *(2,894 episodes)*
- Search for sushi restaurants on Maps *(2,892 episodes)*
- Find coffee shops on Maps *(2,885 episodes)*
- Search for vegetarian restaurants on Maps *(2,867 episodes)*
- Open settings on Google Maps *(2,862 episodes)*
- Search for seafood restaurants on Google Maps *(2,797 episodes)*

## Clock (14 prompts)

- set an alarm *(3,040 episodes)*
- change the clock style *(3,011 episodes)*
- change the clock display to show seconds *(2,990 episodes)*
- change the clock display to digital *(2,985 episodes)*
- set the stopwatch *(2,967 episodes)*
- set the timer *(2,962 episodes)*
- Open the stopwatch *(2,957 episodes)*
- change the clock display to analog *(2,950 episodes)*
- Show me the alarms in the clock app *(2,910 episodes)*
- change alarm snooze length *(2,890 episodes)*
- turn on the 24-hour format for clock *(2,769 episodes)*
- turn on the 12-hour format for clock *(2,725 episodes)*
- change timer sound *(2,714 episodes)*
- open app "Clock" (install if not already installed) *(1 episode)*

## Google Photos (10 prompts)

- See recent photos *(2,814 episodes)*
- find photos in the google photos app *(2,784 episodes)*
- empty trash in google photos *(2,710 episodes)*
- turn off notifications in google photos *(2,648 episodes)*
- open device folders in google photos *(2,632 episodes)*
- check the backup settings in the google photos *(2,628 episodes)*
- visit the assistant section in the google photos *(2,618 episodes)*
- change the upload size in google photos *(2,539 episodes)*
- see creations saved in the google photos *(2,509 episodes)*
- create a new album in the google photos *(2,410 episodes)*

## Contacts (4 prompts)

- Open my contact list *(3,076 episodes)*
- add a contact *(2,886 episodes)*
- add a contact in the contacts app *(2,877 episodes)*
- uninstall "Contacts" *(1 episode)*

## YouTube (4 prompts)

- Open Youtube and go to the subscriptions tab *(2,600 episodes)*
- Show me popular videos on Youtube *(2,521 episodes)*
- Play the last video I watched on Youtube *(2,496 episodes)*
- Open Youtube and go to "Your channel" *(2,486 episodes)*

## Adobe Acrobat Reader: Edit PDF (3 prompts)

- install app "Adobe Acrobat Reader: Edit PDF" *(1 episode)*
- open app "Adobe Acrobat Reader: Edit PDF" (install if not already installed) and go to login screen *(1 episode)*
- open app "Adobe Acrobat Reader: Edit PDF" (install if not already installed), go to login, and select forgot password *(1 episode)*

## Booking.com: Hotels and more (2 prompts)

- open app "Booking.com: Hotels and more" (install if not already installed) and go to login screen *(1 episode)*
- open app "Booking.com: Hotels and more" (install if not already installed), go to login, and select forgot password *(1 episode)*

## DoorDash - Dasher (2 prompts)

- open app "DoorDash - Dasher" (install if not already installed) and go to login screen *(1 episode)*
- open app "DoorDash - Dasher" (install if not already installed), go to login, and select forgot password *(1 episode)*

## DuckDuckGo Privacy Browser (2 prompts)

- open app "DuckDuckGo Privacy Browser" (install if not already installed) and enter user name: "cleaving@outlook.com" and password: "freighters" *(1 episode)*
- open app "DuckDuckGo Privacy Browser" (install if not already installed) and go to login screen *(1 episode)*

## Fetch Rewards (2 prompts)

- install app "Fetch Rewards" *(1 episode)*
- uninstall "Fetch Rewards" *(1 episode)*

## Google Pay: Save, Pay, Manage (2 prompts)

- open app "Google Pay: Save, Pay, Manage" *(1 episode)*
- uninstall "Google Pay: Save, Pay, Manage" *(1 episode)*

## Google Sheets (2 prompts)

- open app "Google Sheets" (install if not already installed) *(1 episode)*
- uninstall "Google Sheets" *(1 episode)*

## HBO Max: Stream TV & Movies (2 prompts)

- open app "HBO Max: Stream TV & Movies" (install if not already installed) *(1 episode)*
- open app "HBO Max: Stream TV & Movies" (install if not already installed) and enter user name: "faring@outlook.com" and password: "appropriately" *(1 episode)*

## Instagram (2 prompts)

- open app "Instagram" *(1 episode)*
- open app "Instagram" (install if not already installed) and go to login screen *(1 episode)*

## Nova Launcher (2 prompts)

- open app "Nova Launcher" (install if not already installed) and enter user name: "haggard@gmail.com" and password: "sadder" *(1 episode)*
- uninstall "Nova Launcher" *(1 episode)*

## Pandora - Music & Podcasts (2 prompts)

- install app "Pandora - Music & Podcasts" *(1 episode)*
- open app "Pandora - Music & Podcasts" (install if not already installed) and go to login screen *(1 episode)*

## Paramount+ | Peak Streaming (2 prompts)

- open app "Paramount+ | Peak Streaming" (install if not already installed) and enter user name: "fostered@yahoo.com" and password: "strong" *(1 episode)*
- open app "Paramount+ | Peak Streaming" (install if not already installed), go to login, and select forgot password *(1 episode)*

## Play Store (2 prompts)

- Show me productivity apps on the Play Store *(2,717 episodes)*
- Show me popular games on the Play Store *(2,658 episodes)*

## PUBG MOBILE (2 prompts)

- open app "PUBG MOBILE" (install if not already installed) and enter user name: "phenomenologically@gmail.com" and password: "artillery" *(1 episode)*
- open app "PUBG MOBILE" (install if not already installed), go to login, and select forgot password *(1 episode)*

## Upside-Cash back on gas & food (2 prompts)

- open app "Upside-Cash back on gas & food" *(1 episode)*
- open app "Upside-Cash back on gas & food" (install if not already installed) *(1 episode)*

## Yahoo Mail (2 prompts)

- open app "Yahoo Mail" (install if not already installed) *(1 episode)*
- uninstall "Yahoo Mail" *(1 episode)*

## Airtel Thanks (1 prompt)

- open app "Airtel Thanks" (install if not already installed) and go to login screen *(1 episode)*

## Chime – Mobile Banking (1 prompt)

- open app "Chime – Mobile Banking" (install if not already installed) *(1 episode)*

## DoorDash - Food Delivery (1 prompt)

- open app "DoorDash - Food Delivery" (install if not already installed) *(1 episode)*

## Etsy: Buy & Sell Unique Items (1 prompt)

- uninstall "Etsy: Buy & Sell Unique Items" *(1 episode)*

## Expedia: Hotels, Flights & Car (1 prompt)

- open app "Expedia: Hotels, Flights & Car" (install if not already installed) *(1 episode)*

## Facebook (1 prompt)

- install app "Facebook" *(1 episode)*

## Facebook Lite (1 prompt)

- open app "Facebook Lite" *(1 episode)*

## Facebook Messenger (1 prompt)

- open app "Facebook Messenger" (install if not already installed) and enter user name: "divorce@inbox.com" and password: "caviar" *(1 episode)*

## File Manager (1 prompt)

- open app "File Manager" (install if not already installed) *(1 episode)*

## Firefox Browser (1 prompt)

- open app "Firefox Browser" *(1 episode)*

## Flipkart Online Shopping App (1 prompt)

- open app "Flipkart Online Shopping App" (install if not already installed) and enter user name: "fostered@gmail.com" and password: "negotiated" *(1 episode)*

## Google Chat (1 prompt)

- open app "Google Chat" (install if not already installed) *(1 episode)*

## Google Find My Device (1 prompt)

- install app "Google Find My Device" *(1 episode)*

## Google Play Movies (1 prompt)

- Open the Play Movies app and select the watchlist tab. *(2,981 episodes)*

## Indeed Job Search (1 prompt)

- open app "Indeed Job Search" (install if not already installed) *(1 episode)*

## Keyboard (Gboard) (1 prompt)

- change keyboard looks *(2,690 episodes)*

## Life360: Find Family & Friends (1 prompt)

- open app "Life360: Find Family & Friends" (install if not already installed), go to login, and select forgot password *(1 episode)*

## LiveIn - Share Your Moment (1 prompt)

- open app "LiveIn - Share Your Moment" (install if not already installed) and enter user name: "certifies@gmail.com" and password: "compartmented" *(1 episode)*

## Mercado Libre (1 prompt)

- uninstall "Mercado Libre" *(1 episode)*

## Move to iOS (1 prompt)

- open app "Move to iOS" (install if not already installed), go to login, and select forgot password *(1 episode)*

## NewsBreak: Local News & Alerts (1 prompt)

- open app "NewsBreak: Local News & Alerts" *(1 episode)*

## Phone (1 prompt)

- Open the phone app and click the voicemail tab. *(2,929 episodes)*

## Pinterest (1 prompt)

- install app "Pinterest" *(1 episode)*

## PlayWell (1 prompt)

- open app "PlayWell" (install if not already installed), go to login, and select forgot password *(1 episode)*

## Reddit (1 prompt)

- install app "Reddit" *(1 episode)*

## Spotify (1 prompt)

- install app "Spotify" *(1 episode)*

## Truecaller (1 prompt)

- open app "Truecaller" (install if not already installed) *(2 episodes)*

## Venmo (1 prompt)

- open app "Venmo" (install if not already installed), go to login, and select forgot password *(1 episode)*

## Viber Messenger (1 prompt)

- open app "Viber Messenger" *(1 episode)*

## WhatsApp Messenger (1 prompt)

- open app "WhatsApp Messenger" (install if not already installed), go to login, and select forgot password *(1 episode)*

# Install — 670 prompts across 92 apps

Tasks for installing/uninstalling apps and logging into apps (including forgot-password flows) for 88 Play Store apps. Prompts are grouped by the target app named in the instruction; non-app goals are grouped by the app where the task is performed.

## Settings (48 prompts)

- Open display settings *(4 episodes)*
- Turn on the flashlight *(4 episodes)*
- Go to location settings *(3 episodes)*
- Open privacy settings *(3 episodes)*
- Open settings *(3 episodes)*
- check android version *(3 episodes)*
- check data usage *(3 episodes)*
- open wifi settings *(3 episodes)*
- turn on bluetooth scan *(3 episodes)*
- turn on location history *(3 episodes)*
- Go to Android settings *(2 episodes)*
- Go to accessibility settings *(2 episodes)*
- Go to network settings *(2 episodes)*
- Go to wifi settings *(2 episodes)*
- Open Android settings *(2 episodes)*
- Open internet settings *(2 episodes)*
- Open notification settings *(2 episodes)*
- Open wifi settings *(2 episodes)*
- Set the phone to "Do not disturb". *(2 episodes)*
- Turn off the flashlight *(2 episodes)*
- check google app version *(2 episodes)*
- check out phone information *(2 episodes)*
- check storage *(2 episodes)*
- delete location history *(2 episodes)*
- toggle notification dots *(2 episodes)*
- turn off location *(2 episodes)*
- turn on wifi *(2 episodes)*
- Go to battery settings *(1 episode)*
- Go to display settings *(1 episode)*
- Go to notification settings *(1 episode)*
- Go to privacy settings *(1 episode)*
- Go to sound settings *(1 episode)*
- Open location settings *(1 episode)*
- Open sound settings *(1 episode)*
- change notifications settings *(1 episode)*
- change text size in settings app *(1 episode)*
- stop showing notifications on the lock screen *(1 episode)*
- toggle airplane mode *(1 episode)*
- toggle improve location accuracy *(1 episode)*
- toggle location history *(1 episode)*
- toggle show notifications on the lock screen *(1 episode)*
- toggle sleep mode *(1 episode)*
- turn notification dots off *(1 episode)*
- turn off improve location accuracy *(1 episode)*
- turn off location history *(1 episode)*
- turn off sleep mode *(1 episode)*
- turn on airplane mode *(1 episode)*
- turn on sleep mode *(1 episode)*

## Chrome (23 prompts)

- open app "Google Chrome" *(51 episodes)*
- open app "Google Chrome" (install if not already installed) *(43 episodes)*
- uninstall "Google Chrome" *(35 episodes)*
- install app "Google Chrome" *(30 episodes)*
- turn pop-ups on in chrome *(3 episodes)*
- clear history in the chrome app *(2 episodes)*
- open chrome privacy settings *(2 episodes)*
- read, delete, or share a saved page in the chrome app *(2 episodes)*
- refresh tabs in the chrome app *(2 episodes)*
- set default search engine in the chrome app *(2 episodes)*
- turn pop-ups off in chrome *(2 episodes)*
- Open Chrome and go to settings *(1 episode)*
- Open Chrome and go to the settings page *(1 episode)*
- Open Google Chrome and open the bookmarks view *(1 episode)*
- change your default location settings in chrome *(1 episode)*
- clear all cookies in the chrome app *(1 episode)*
- manage bookmarks in the chrome app *(1 episode)*
- open a bookmark in the chrome app *(1 episode)*
- open chrome and create a bookmark for the current page *(1 episode)*
- see sites visited before in the chrome app *(1 episode)*
- toggle data saver in the chrome app *(1 episode)*
- toggle javascript in the chrome app *(1 episode)*
- turn off translation in the chrome app *(1 episode)*

## Gmail (21 prompts)

- install app "Gmail" *(73 episodes)*
- open app "Gmail" (install if not already installed) *(66 episodes)*
- uninstall "Gmail" *(60 episodes)*
- open app "Gmail" *(52 episodes)*
- open app "Gmail" (install if not already installed), go to login, and select forgot password *(25 episodes)*
- open app "Gmail" (install if not already installed) and enter user name: "undecidable@inbox.com" and password: "discouraging" *(19 episodes)*
- open app "Gmail" (install if not already installed) and go to login screen *(19 episodes)*
- make emails show in primary in the gmail app *(5 episodes)*
- add a label to a message in the gmail app *(2 episodes)*
- move a message to another label in the gmail app *(2 episodes)*
- move an email to a new category in the gmail app *(2 episodes)*
- toggle priority inbox in the gmail app *(2 episodes)*
- turn off notifications settings in the gmail app *(2 episodes)*
- turn smart compose on in the gmail app *(2 episodes)*
- change notification settings in the gmail app *(1 episode)*
- delete a single message in the gmail app *(1 episode)*
- delete the emails in spam in the gmail app *(1 episode)*
- remove spam from my inbox in the gmail app *(1 episode)*
- star an email in the gmail app *(1 episode)*
- toggle notifications settings in the gmail app *(1 episode)*
- turn off smart reply in the gmail app *(1 episode)*

## Clock (15 prompts)

- uninstall "Clock" *(57 episodes)*
- open app "Clock" *(53 episodes)*
- open app "Clock" (install if not already installed) *(38 episodes)*
- install app "Clock" *(37 episodes)*
- Show me the alarms in the clock app *(3 episodes)*
- change the clock display to show seconds *(3 episodes)*
- set an alarm *(3 episodes)*
- set the stopwatch *(3 episodes)*
- change the clock display to digital *(2 episodes)*
- change the clock style *(2 episodes)*
- change timer sound *(2 episodes)*
- change alarm snooze length *(1 episode)*
- change the clock display to analog *(1 episode)*
- set the timer *(1 episode)*
- turn on the 12-hour format for clock *(1 episode)*

## Google Maps (14 prompts)

- open app "Google Maps" *(59 episodes)*
- install app "Google Maps" *(49 episodes)*
- open app "Google Maps" (install if not already installed) *(37 episodes)*
- uninstall "Google Maps" *(32 episodes)*
- Go to Maps *(2 episodes)*
- Open Google Maps *(2 episodes)*
- Open Maps and search for coffee *(2 episodes)*
- Open settings on Google Maps *(2 episodes)*
- Search for seafood restaurants on Google Maps *(2 episodes)*
- Search for vegetarian restaurants on Maps *(2 episodes)*
- Go to Google maps *(1 episode)*
- Open Google Maps and go to "Timeline" *(1 episode)*
- Search for Italian restaurants on Maps *(1 episode)*
- Search for sushi restaurants on Maps *(1 episode)*

## Google Calendar (12 prompts)

- uninstall "Google Calendar" *(57 episodes)*
- install app "Google Calendar" *(48 episodes)*
- open app "Google Calendar" (install if not already installed) *(41 episodes)*
- open app "Google Calendar" *(40 episodes)*
- Open the calendar and show me this week's events? *(3 episodes)*
- Do I have any events tomorrow? *(2 episodes)*
- Open calendar and show me the first week of next month *(2 episodes)*
- Open calendar and show me the fourth week of next month *(2 episodes)*
- What's on my calendar today? *(2 episodes)*
- Do I have any events today? *(1 episode)*
- What's on my calendar tomorrow? *(1 episode)*
- When is my next appointment? *(1 episode)*

## Google Photos (11 prompts)

- uninstall "Google Photos" *(55 episodes)*
- open app "Google Photos" *(47 episodes)*
- open app "Google Photos" (install if not already installed) *(43 episodes)*
- install app "Google Photos" *(37 episodes)*
- turn off notifications in google photos *(3 episodes)*
- empty trash in google photos *(2 episodes)*
- open device folders in google photos *(2 episodes)*
- change the upload size in google photos *(1 episode)*
- check the backup settings in the google photos *(1 episode)*
- find photos in the google photos app *(1 episode)*
- see creations saved in the google photos *(1 episode)*

## Adobe Acrobat Reader (7 prompts)

- open app "Adobe Acrobat Reader" *(76 episodes)*
- install app "Adobe Acrobat Reader" *(67 episodes)*
- uninstall "Adobe Acrobat Reader" *(62 episodes)*
- open app "Adobe Acrobat Reader" (install if not already installed) *(50 episodes)*
- open app "Adobe Acrobat Reader" (install if not already installed) and go to login screen *(31 episodes)*
- open app "Adobe Acrobat Reader" (install if not already installed) and enter user name: "nondescriptly@inbox.com" and password: "negating" *(22 episodes)*
- open app "Adobe Acrobat Reader" (install if not already installed), go to login, and select forgot password *(19 episodes)*

## Adobe Acrobat Reader: Edit PDF (7 prompts)

- open app "Adobe Acrobat Reader: Edit PDF" (install if not already installed) *(73 episodes)*
- install app "Adobe Acrobat Reader: Edit PDF" *(66 episodes)*
- open app "Adobe Acrobat Reader: Edit PDF" *(66 episodes)*
- uninstall "Adobe Acrobat Reader: Edit PDF" *(53 episodes)*
- open app "Adobe Acrobat Reader: Edit PDF" (install if not already installed) and go to login screen *(23 episodes)*
- open app "Adobe Acrobat Reader: Edit PDF" (install if not already installed), go to login, and select forgot password *(19 episodes)*
- open app "Adobe Acrobat Reader: Edit PDF" (install if not already installed) and enter user name: "arthritis@inbox.com" and password: "scythes" *(18 episodes)*

## Adobe Express: Graphic Design (7 prompts)

- install app "Adobe Express: Graphic Design" *(80 episodes)*
- open app "Adobe Express: Graphic Design" *(70 episodes)*
- uninstall "Adobe Express: Graphic Design" *(63 episodes)*
- open app "Adobe Express: Graphic Design" (install if not already installed) *(51 episodes)*
- open app "Adobe Express: Graphic Design" (install if not already installed) and go to login screen *(25 episodes)*
- open app "Adobe Express: Graphic Design" (install if not already installed) and enter user name: "deliveries@gmail.com" and password: "regimentation" *(24 episodes)*
- open app "Adobe Express: Graphic Design" (install if not already installed), go to login, and select forgot password *(21 episodes)*

## Airtel Thanks (7 prompts)

- open app "Airtel Thanks" *(81 episodes)*
- install app "Airtel Thanks" *(66 episodes)*
- open app "Airtel Thanks" (install if not already installed) *(57 episodes)*
- uninstall "Airtel Thanks" *(57 episodes)*
- open app "Airtel Thanks" (install if not already installed) and go to login screen *(26 episodes)*
- open app "Airtel Thanks" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "Airtel Thanks" (install if not already installed) and enter user name: "acclaimed@inbox.com" and password: "dichotomize" *(14 episodes)*

## AliExpress (7 prompts)

- open app "AliExpress" *(62 episodes)*
- open app "AliExpress" (install if not already installed) *(60 episodes)*
- install app "AliExpress" *(52 episodes)*
- uninstall "AliExpress" *(52 episodes)*
- open app "AliExpress" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "AliExpress" (install if not already installed) and enter user name: "orangutan@inbox.com" and password: "Lyons" *(20 episodes)*
- open app "AliExpress" (install if not already installed) and go to login screen *(14 episodes)*

## Booking.com: Hotels and more (7 prompts)

- install app "Booking.com: Hotels and more" *(77 episodes)*
- uninstall "Booking.com: Hotels and more" *(68 episodes)*
- open app "Booking.com: Hotels and more" *(63 episodes)*
- open app "Booking.com: Hotels and more" (install if not already installed) *(60 episodes)*
- open app "Booking.com: Hotels and more" (install if not already installed) and enter user name: "misting@outlook.com" and password: "blandly" *(25 episodes)*
- open app "Booking.com: Hotels and more" (install if not already installed) and go to login screen *(22 episodes)*
- open app "Booking.com: Hotels and more" (install if not already installed), go to login, and select forgot password *(17 episodes)*

## Cash App (7 prompts)

- uninstall "Cash App" *(70 episodes)*
- open app "Cash App" (install if not already installed) *(61 episodes)*
- open app "Cash App" *(58 episodes)*
- install app "Cash App" *(47 episodes)*
- open app "Cash App" (install if not already installed) and go to login screen *(29 episodes)*
- open app "Cash App" (install if not already installed) and enter user name: "submodules@gmail.com" and password: "heavenly" *(23 episodes)*
- open app "Cash App" (install if not already installed), go to login, and select forgot password *(15 episodes)*

## Chime – Mobile Banking (7 prompts)

- install app "Chime – Mobile Banking" *(55 episodes)*
- open app "Chime – Mobile Banking" *(49 episodes)*
- uninstall "Chime – Mobile Banking" *(47 episodes)*
- open app "Chime – Mobile Banking" (install if not already installed) *(45 episodes)*
- open app "Chime – Mobile Banking" (install if not already installed) and go to login screen *(25 episodes)*
- open app "Chime – Mobile Banking" (install if not already installed), go to login, and select forgot password *(21 episodes)*
- open app "Chime – Mobile Banking" (install if not already installed) and enter user name: "bullfrog@inbox.com" and password: "breaker" *(19 episodes)*

## ColorNote Notepad Notes (7 prompts)

- open app "ColorNote Notepad Notes" (install if not already installed) *(74 episodes)*
- uninstall "ColorNote Notepad Notes" *(65 episodes)*
- open app "ColorNote Notepad Notes" *(61 episodes)*
- install app "ColorNote Notepad Notes" *(55 episodes)*
- open app "ColorNote Notepad Notes" (install if not already installed) and go to login screen *(29 episodes)*
- open app "ColorNote Notepad Notes" (install if not already installed) and enter user name: "unbridled@gmail.com" and password: "regularly" *(20 episodes)*
- open app "ColorNote Notepad Notes" (install if not already installed), go to login, and select forgot password *(15 episodes)*

## DoorDash - Dasher (7 prompts)

- install app "DoorDash - Dasher" *(77 episodes)*
- open app "DoorDash - Dasher" *(77 episodes)*
- open app "DoorDash - Dasher" (install if not already installed) *(76 episodes)*
- uninstall "DoorDash - Dasher" *(58 episodes)*
- open app "DoorDash - Dasher" (install if not already installed) and enter user name: "resistor@inbox.com" and password: "cholera" *(23 episodes)*
- open app "DoorDash - Dasher" (install if not already installed) and go to login screen *(20 episodes)*
- open app "DoorDash - Dasher" (install if not already installed), go to login, and select forgot password *(18 episodes)*

## DoorDash - Food Delivery (7 prompts)

- open app "DoorDash - Food Delivery" *(72 episodes)*
- open app "DoorDash - Food Delivery" (install if not already installed) *(66 episodes)*
- install app "DoorDash - Food Delivery" *(63 episodes)*
- uninstall "DoorDash - Food Delivery" *(54 episodes)*
- open app "DoorDash - Food Delivery" (install if not already installed), go to login, and select forgot password *(25 episodes)*
- open app "DoorDash - Food Delivery" (install if not already installed) and go to login screen *(23 episodes)*
- open app "DoorDash - Food Delivery" (install if not already installed) and enter user name: "Richard@outlook.com" and password: "informally" *(20 episodes)*

## DuckDuckGo Privacy Browser (7 prompts)

- open app "DuckDuckGo Privacy Browser" (install if not already installed) *(69 episodes)*
- open app "DuckDuckGo Privacy Browser" *(68 episodes)*
- uninstall "DuckDuckGo Privacy Browser" *(62 episodes)*
- install app "DuckDuckGo Privacy Browser" *(58 episodes)*
- open app "DuckDuckGo Privacy Browser" (install if not already installed) and enter user name: "cleaving@outlook.com" and password: "freighters" *(27 episodes)*
- open app "DuckDuckGo Privacy Browser" (install if not already installed) and go to login screen *(27 episodes)*
- open app "DuckDuckGo Privacy Browser" (install if not already installed), go to login, and select forgot password *(27 episodes)*

## Duolingo: language lessons (7 prompts)

- install app "Duolingo: language lessons" *(77 episodes)*
- uninstall "Duolingo: language lessons" *(69 episodes)*
- open app "Duolingo: language lessons" *(67 episodes)*
- open app "Duolingo: language lessons" (install if not already installed) *(62 episodes)*
- open app "Duolingo: language lessons" (install if not already installed) and go to login screen *(31 episodes)*
- open app "Duolingo: language lessons" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "Duolingo: language lessons" (install if not already installed) and enter user name: "omens@gmail.com" and password: "casks" *(20 episodes)*

## eBay: The shopping marketplace (7 prompts)

- open app "eBay: The shopping marketplace" *(73 episodes)*
- install app "eBay: The shopping marketplace" *(68 episodes)*
- open app "eBay: The shopping marketplace" (install if not already installed) *(63 episodes)*
- uninstall "eBay: The shopping marketplace" *(60 episodes)*
- open app "eBay: The shopping marketplace" (install if not already installed) and go to login screen *(26 episodes)*
- open app "eBay: The shopping marketplace" (install if not already installed), go to login, and select forgot password *(22 episodes)*
- open app "eBay: The shopping marketplace" (install if not already installed) and enter user name: "articulated@icloud.com" and password: "excluding" *(17 episodes)*

## Etsy: Buy & Sell Unique Items (7 prompts)

- install app "Etsy: Buy & Sell Unique Items" *(67 episodes)*
- uninstall "Etsy: Buy & Sell Unique Items" *(65 episodes)*
- open app "Etsy: Buy & Sell Unique Items" *(56 episodes)*
- open app "Etsy: Buy & Sell Unique Items" (install if not already installed) *(49 episodes)*
- open app "Etsy: Buy & Sell Unique Items" (install if not already installed) and enter user name: "camp@inbox.com" and password: "unrelated" *(31 episodes)*
- open app "Etsy: Buy & Sell Unique Items" (install if not already installed) and go to login screen *(25 episodes)*
- open app "Etsy: Buy & Sell Unique Items" (install if not already installed), go to login, and select forgot password *(16 episodes)*

## Expedia: Hotels, Flights & Car (7 prompts)

- install app "Expedia: Hotels, Flights & Car" *(67 episodes)*
- open app "Expedia: Hotels, Flights & Car" *(64 episodes)*
- open app "Expedia: Hotels, Flights & Car" (install if not already installed) *(62 episodes)*
- uninstall "Expedia: Hotels, Flights & Car" *(55 episodes)*
- open app "Expedia: Hotels, Flights & Car" (install if not already installed) and go to login screen *(27 episodes)*
- open app "Expedia: Hotels, Flights & Car" (install if not already installed), go to login, and select forgot password *(19 episodes)*
- open app "Expedia: Hotels, Flights & Car" (install if not already installed) and enter user name: "crusader@outlook.com" and password: "Toryize" *(18 episodes)*

## Facebook (7 prompts)

- install app "Facebook" *(70 episodes)*
- open app "Facebook" *(68 episodes)*
- uninstall "Facebook" *(67 episodes)*
- open app "Facebook" (install if not already installed) *(57 episodes)*
- open app "Facebook" (install if not already installed) and go to login screen *(28 episodes)*
- open app "Facebook" (install if not already installed) and enter user name: "resultants@gmail.com" and password: "earned" *(21 episodes)*
- open app "Facebook" (install if not already installed), go to login, and select forgot password *(21 episodes)*

## Facebook Lite (7 prompts)

- open app "Facebook Lite" (install if not already installed) *(67 episodes)*
- open app "Facebook Lite" *(63 episodes)*
- uninstall "Facebook Lite" *(58 episodes)*
- install app "Facebook Lite" *(51 episodes)*
- open app "Facebook Lite" (install if not already installed) and enter user name: "suppers@inbox.com" and password: "downplayed" *(30 episodes)*
- open app "Facebook Lite" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "Facebook Lite" (install if not already installed) and go to login screen *(17 episodes)*

## Facebook Messenger (7 prompts)

- open app "Facebook Messenger" (install if not already installed) *(68 episodes)*
- uninstall "Facebook Messenger" *(66 episodes)*
- install app "Facebook Messenger" *(61 episodes)*
- open app "Facebook Messenger" *(60 episodes)*
- open app "Facebook Messenger" (install if not already installed) and go to login screen *(22 episodes)*
- open app "Facebook Messenger" (install if not already installed) and enter user name: "divorce@inbox.com" and password: "caviar" *(20 episodes)*
- open app "Facebook Messenger" (install if not already installed), go to login, and select forgot password *(15 episodes)*

## Fetch Rewards (7 prompts)

- open app "Fetch Rewards" *(74 episodes)*
- uninstall "Fetch Rewards" *(71 episodes)*
- install app "Fetch Rewards" *(69 episodes)*
- open app "Fetch Rewards" (install if not already installed) *(48 episodes)*
- open app "Fetch Rewards" (install if not already installed) and enter user name: "Westwood@yahoo.com" and password: "qualifying" *(31 episodes)*
- open app "Fetch Rewards" (install if not already installed) and go to login screen *(27 episodes)*
- open app "Fetch Rewards" (install if not already installed), go to login, and select forgot password *(16 episodes)*

## Firefox Browser (7 prompts)

- open app "Firefox Browser" *(78 episodes)*
- open app "Firefox Browser" (install if not already installed) *(69 episodes)*
- uninstall "Firefox Browser" *(58 episodes)*
- install app "Firefox Browser" *(56 episodes)*
- open app "Firefox Browser" (install if not already installed), go to login, and select forgot password *(27 episodes)*
- open app "Firefox Browser" (install if not already installed) and enter user name: "hashed@outlook.com" and password: "congestive" *(20 episodes)*
- open app "Firefox Browser" (install if not already installed) and go to login screen *(17 episodes)*

## Flipkart Online Shopping App (7 prompts)

- install app "Flipkart Online Shopping App" *(70 episodes)*
- uninstall "Flipkart Online Shopping App" *(62 episodes)*
- open app "Flipkart Online Shopping App" *(49 episodes)*
- open app "Flipkart Online Shopping App" (install if not already installed) *(45 episodes)*
- open app "Flipkart Online Shopping App" (install if not already installed) and go to login screen *(25 episodes)*
- open app "Flipkart Online Shopping App" (install if not already installed) and enter user name: "fostered@gmail.com" and password: "negotiated" *(17 episodes)*
- open app "Flipkart Online Shopping App" (install if not already installed), go to login, and select forgot password *(17 episodes)*

## Grab (7 prompts)

- install app "Grab" *(69 episodes)*
- open app "Grab" *(67 episodes)*
- open app "Grab" (install if not already installed) *(63 episodes)*
- uninstall "Grab" *(57 episodes)*
- open app "Grab" (install if not already installed) and go to login screen *(24 episodes)*
- open app "Grab" (install if not already installed), go to login, and select forgot password *(20 episodes)*
- open app "Grab" (install if not already installed) and enter user name: "interspersion@gmail.com" and password: "aristocrats" *(19 episodes)*

## HBO Max: Stream TV & Movies (7 prompts)

- install app "HBO Max: Stream TV & Movies" *(61 episodes)*
- uninstall "HBO Max: Stream TV & Movies" *(57 episodes)*
- open app "HBO Max: Stream TV & Movies" (install if not already installed) *(54 episodes)*
- open app "HBO Max: Stream TV & Movies" *(48 episodes)*
- open app "HBO Max: Stream TV & Movies" (install if not already installed), go to login, and select forgot password *(26 episodes)*
- open app "HBO Max: Stream TV & Movies" (install if not already installed) and go to login screen *(24 episodes)*
- open app "HBO Max: Stream TV & Movies" (install if not already installed) and enter user name: "faring@outlook.com" and password: "appropriately" *(19 episodes)*

## Indeed Job Search (7 prompts)

- install app "Indeed Job Search" *(82 episodes)*
- open app "Indeed Job Search" *(68 episodes)*
- open app "Indeed Job Search" (install if not already installed) *(59 episodes)*
- uninstall "Indeed Job Search" *(50 episodes)*
- open app "Indeed Job Search" (install if not already installed) and enter user name: "quixotic@inbox.com" and password: "microphones" *(39 episodes)*
- open app "Indeed Job Search" (install if not already installed) and go to login screen *(32 episodes)*
- open app "Indeed Job Search" (install if not already installed), go to login, and select forgot password *(21 episodes)*

## Instagram (7 prompts)

- open app "Instagram" (install if not already installed) *(80 episodes)*
- uninstall "Instagram" *(69 episodes)*
- open app "Instagram" *(56 episodes)*
- install app "Instagram" *(53 episodes)*
- open app "Instagram" (install if not already installed) and enter user name: "nobler@yahoo.com" and password: "foraging" *(30 episodes)*
- open app "Instagram" (install if not already installed) and go to login screen *(25 episodes)*
- open app "Instagram" (install if not already installed), go to login, and select forgot password *(20 episodes)*

## Life360: Find Family & Friends (7 prompts)

- install app "Life360: Find Family & Friends" *(69 episodes)*
- uninstall "Life360: Find Family & Friends" *(66 episodes)*
- open app "Life360: Find Family & Friends" *(65 episodes)*
- open app "Life360: Find Family & Friends" (install if not already installed) *(56 episodes)*
- open app "Life360: Find Family & Friends" (install if not already installed) and go to login screen *(28 episodes)*
- open app "Life360: Find Family & Friends" (install if not already installed), go to login, and select forgot password *(23 episodes)*
- open app "Life360: Find Family & Friends" (install if not already installed) and enter user name: "gusts@gmail.com" and password: "assurers" *(22 episodes)*

## LinkedIn (7 prompts)

- uninstall "LinkedIn" *(68 episodes)*
- install app "LinkedIn" *(67 episodes)*
- open app "LinkedIn" (install if not already installed) *(66 episodes)*
- open app "LinkedIn" *(63 episodes)*
- open app "LinkedIn" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "LinkedIn" (install if not already installed) and go to login screen *(21 episodes)*
- open app "LinkedIn" (install if not already installed) and enter user name: "dirt@inbox.com" and password: "receptionist" *(18 episodes)*

## LiveIn - Share Your Moment (7 prompts)

- install app "LiveIn - Share Your Moment" *(70 episodes)*
- open app "LiveIn - Share Your Moment" *(70 episodes)*
- uninstall "LiveIn - Share Your Moment" *(62 episodes)*
- open app "LiveIn - Share Your Moment" (install if not already installed) *(59 episodes)*
- open app "LiveIn - Share Your Moment" (install if not already installed) and go to login screen *(30 episodes)*
- open app "LiveIn - Share Your Moment" (install if not already installed) and enter user name: "certifies@gmail.com" and password: "compartmented" *(26 episodes)*
- open app "LiveIn - Share Your Moment" (install if not already installed), go to login, and select forgot password *(19 episodes)*

## Lyft - Rideshare, Bikes, Scooters & Transit (7 prompts)

- open app "Lyft - Rideshare, Bikes, Scooters & Transit" (install if not already installed) *(70 episodes)*
- open app "Lyft - Rideshare, Bikes, Scooters & Transit" *(69 episodes)*
- install app "Lyft - Rideshare, Bikes, Scooters & Transit" *(63 episodes)*
- uninstall "Lyft - Rideshare, Bikes, Scooters & Transit" *(60 episodes)*
- open app "Lyft - Rideshare, Bikes, Scooters & Transit" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "Lyft - Rideshare, Bikes, Scooters & Transit" (install if not already installed) and go to login screen *(19 episodes)*
- open app "Lyft - Rideshare, Bikes, Scooters & Transit" (install if not already installed) and enter user name: "deliberating@gmail.com" and password: "preyed" *(16 episodes)*

## McDonald's (7 prompts)

- open app "McDonald's" *(67 episodes)*
- install app "McDonald's" *(64 episodes)*
- open app "McDonald's" (install if not already installed) *(62 episodes)*
- uninstall "McDonald's" *(55 episodes)*
- open app "McDonald's" (install if not already installed) and enter user name: "copes@yahoo.com" and password: "Rhenish" *(23 episodes)*
- open app "McDonald's" (install if not already installed) and go to login screen *(21 episodes)*
- open app "McDonald's" (install if not already installed), go to login, and select forgot password *(21 episodes)*

## Mercado Libre (7 prompts)

- open app "Mercado Libre" (install if not already installed) *(84 episodes)*
- open app "Mercado Libre" *(67 episodes)*
- install app "Mercado Libre" *(65 episodes)*
- uninstall "Mercado Libre" *(60 episodes)*
- open app "Mercado Libre" (install if not already installed) and enter user name: "tolerating@yahoo.com" and password: "Kepler" *(23 episodes)*
- open app "Mercado Libre" (install if not already installed), go to login, and select forgot password *(23 episodes)*
- open app "Mercado Libre" (install if not already installed) and go to login screen *(22 episodes)*

## Messages (7 prompts)

- open app "Messages" *(72 episodes)*
- open app "Messages" (install if not already installed) *(71 episodes)*
- install app "Messages" *(54 episodes)*
- uninstall "Messages" *(53 episodes)*
- open app "Messages" (install if not already installed) and enter user name: "Hersey@inbox.com" and password: "facings" *(27 episodes)*
- open app "Messages" (install if not already installed), go to login, and select forgot password *(27 episodes)*
- open app "Messages" (install if not already installed) and go to login screen *(17 episodes)*

## Messenger Lite (7 prompts)

- install app "Messenger Lite" *(72 episodes)*
- open app "Messenger Lite" (install if not already installed) *(72 episodes)*
- open app "Messenger Lite" *(66 episodes)*
- uninstall "Messenger Lite" *(60 episodes)*
- open app "Messenger Lite" (install if not already installed), go to login, and select forgot password *(29 episodes)*
- open app "Messenger Lite" (install if not already installed) and enter user name: "cataclysmic@outlook.com" and password: "victoriously" *(28 episodes)*
- open app "Messenger Lite" (install if not already installed) and go to login screen *(24 episodes)*

## Microsoft Authenticator (7 prompts)

- install app "Microsoft Authenticator" *(77 episodes)*
- uninstall "Microsoft Authenticator" *(70 episodes)*
- open app "Microsoft Authenticator" *(61 episodes)*
- open app "Microsoft Authenticator" (install if not already installed) *(54 episodes)*
- open app "Microsoft Authenticator" (install if not already installed) and go to login screen *(26 episodes)*
- open app "Microsoft Authenticator" (install if not already installed), go to login, and select forgot password *(25 episodes)*
- open app "Microsoft Authenticator" (install if not already installed) and enter user name: "Cornell@yahoo.com" and password: "bothersome" *(23 episodes)*

## Microsoft Excel (7 prompts)

- open app "Microsoft Excel" *(78 episodes)*
- install app "Microsoft Excel" *(70 episodes)*
- open app "Microsoft Excel" (install if not already installed) *(70 episodes)*
- uninstall "Microsoft Excel" *(69 episodes)*
- open app "Microsoft Excel" (install if not already installed) and go to login screen *(24 episodes)*
- open app "Microsoft Excel" (install if not already installed) and enter user name: "kidnappers@icloud.com" and password: "Bessemerizes" *(22 episodes)*
- open app "Microsoft Excel" (install if not already installed), go to login, and select forgot password *(20 episodes)*

## Microsoft Outlook (7 prompts)

- open app "Microsoft Outlook" *(79 episodes)*
- open app "Microsoft Outlook" (install if not already installed) *(76 episodes)*
- uninstall "Microsoft Outlook" *(70 episodes)*
- install app "Microsoft Outlook" *(61 episodes)*
- open app "Microsoft Outlook" (install if not already installed) and go to login screen *(22 episodes)*
- open app "Microsoft Outlook" (install if not already installed) and enter user name: "brand@gmail.com" and password: "persuasiveness" *(19 episodes)*
- open app "Microsoft Outlook" (install if not already installed), go to login, and select forgot password *(11 episodes)*

## Move to iOS (7 prompts)

- install app "Move to iOS" *(68 episodes)*
- open app "Move to iOS" *(68 episodes)*
- open app "Move to iOS" (install if not already installed) *(63 episodes)*
- uninstall "Move to iOS" *(62 episodes)*
- open app "Move to iOS" (install if not already installed) and go to login screen *(32 episodes)*
- open app "Move to iOS" (install if not already installed), go to login, and select forgot password *(25 episodes)*
- open app "Move to iOS" (install if not already installed) and enter user name: "Decca@icloud.com" and password: "reabbreviate" *(20 episodes)*

## NewsBreak: Local News & Alerts (7 prompts)

- open app "NewsBreak: Local News & Alerts" *(73 episodes)*
- open app "NewsBreak: Local News & Alerts" (install if not already installed) *(73 episodes)*
- uninstall "NewsBreak: Local News & Alerts" *(73 episodes)*
- install app "NewsBreak: Local News & Alerts" *(64 episodes)*
- open app "NewsBreak: Local News & Alerts" (install if not already installed) and go to login screen *(28 episodes)*
- open app "NewsBreak: Local News & Alerts" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "NewsBreak: Local News & Alerts" (install if not already installed) and enter user name: "switch@outlook.com" and password: "fabrics" *(22 episodes)*

## Nova Launcher (7 prompts)

- open app "Nova Launcher" *(87 episodes)*
- open app "Nova Launcher" (install if not already installed) *(80 episodes)*
- install app "Nova Launcher" *(66 episodes)*
- uninstall "Nova Launcher" *(60 episodes)*
- open app "Nova Launcher" (install if not already installed), go to login, and select forgot password *(29 episodes)*
- open app "Nova Launcher" (install if not already installed) and enter user name: "haggard@gmail.com" and password: "sadder" *(23 episodes)*
- open app "Nova Launcher" (install if not already installed) and go to login screen *(20 episodes)*

## Pandora - Music & Podcasts (7 prompts)

- install app "Pandora - Music & Podcasts" *(77 episodes)*
- open app "Pandora - Music & Podcasts" *(73 episodes)*
- uninstall "Pandora - Music & Podcasts" *(65 episodes)*
- open app "Pandora - Music & Podcasts" (install if not already installed) *(47 episodes)*
- open app "Pandora - Music & Podcasts" (install if not already installed) and go to login screen *(27 episodes)*
- open app "Pandora - Music & Podcasts" (install if not already installed) and enter user name: "creator@yahoo.com" and password: "valuable" *(20 episodes)*
- open app "Pandora - Music & Podcasts" (install if not already installed), go to login, and select forgot password *(19 episodes)*

## Paramount+ | Peak Streaming (7 prompts)

- install app "Paramount+ | Peak Streaming" *(68 episodes)*
- uninstall "Paramount+ | Peak Streaming" *(66 episodes)*
- open app "Paramount+ | Peak Streaming" *(58 episodes)*
- open app "Paramount+ | Peak Streaming" (install if not already installed) *(47 episodes)*
- open app "Paramount+ | Peak Streaming" (install if not already installed) and enter user name: "fostered@yahoo.com" and password: "strong" *(32 episodes)*
- open app "Paramount+ | Peak Streaming" (install if not already installed), go to login, and select forgot password *(21 episodes)*
- open app "Paramount+ | Peak Streaming" (install if not already installed) and go to login screen *(16 episodes)*

## Pinterest (7 prompts)

- open app "Pinterest" *(67 episodes)*
- open app "Pinterest" (install if not already installed) *(63 episodes)*
- uninstall "Pinterest" *(61 episodes)*
- install app "Pinterest" *(57 episodes)*
- open app "Pinterest" (install if not already installed) and go to login screen *(26 episodes)*
- open app "Pinterest" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "Pinterest" (install if not already installed) and enter user name: "Switzerland@yahoo.com" and password: "arithmetics" *(15 episodes)*

## PlayWell (7 prompts)

- uninstall "PlayWell" *(72 episodes)*
- open app "PlayWell" (install if not already installed) *(71 episodes)*
- install app "PlayWell" *(65 episodes)*
- open app "PlayWell" *(65 episodes)*
- open app "PlayWell" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "PlayWell" (install if not already installed) and go to login screen *(22 episodes)*
- open app "PlayWell" (install if not already installed) and enter user name: "metric@gmail.com" and password: "bumblebee" *(18 episodes)*

## Pluto TV - Live TV and Movies (7 prompts)

- install app "Pluto TV - Live TV and Movies" *(76 episodes)*
- uninstall "Pluto TV - Live TV and Movies" *(74 episodes)*
- open app "Pluto TV - Live TV and Movies" *(62 episodes)*
- open app "Pluto TV - Live TV and Movies" (install if not already installed) *(53 episodes)*
- open app "Pluto TV - Live TV and Movies" (install if not already installed) and go to login screen *(25 episodes)*
- open app "Pluto TV - Live TV and Movies" (install if not already installed), go to login, and select forgot password *(20 episodes)*
- open app "Pluto TV - Live TV and Movies" (install if not already installed) and enter user name: "wools@yahoo.com" and password: "misplacing" *(17 episodes)*

## PUBG MOBILE (7 prompts)

- open app "PUBG MOBILE" *(72 episodes)*
- uninstall "PUBG MOBILE" *(72 episodes)*
- install app "PUBG MOBILE" *(67 episodes)*
- open app "PUBG MOBILE" (install if not already installed) *(66 episodes)*
- open app "PUBG MOBILE" (install if not already installed) and enter user name: "phenomenologically@gmail.com" and password: "artillery" *(28 episodes)*
- open app "PUBG MOBILE" (install if not already installed) and go to login screen *(20 episodes)*
- open app "PUBG MOBILE" (install if not already installed), go to login, and select forgot password *(15 episodes)*

## Reddit (7 prompts)

- install app "Reddit" *(70 episodes)*
- uninstall "Reddit" *(70 episodes)*
- open app "Reddit" *(58 episodes)*
- open app "Reddit" (install if not already installed) *(57 episodes)*
- open app "Reddit" (install if not already installed) and go to login screen *(30 episodes)*
- open app "Reddit" (install if not already installed), go to login, and select forgot password *(21 episodes)*
- open app "Reddit" (install if not already installed) and enter user name: "issues@yahoo.com" and password: "belt" *(19 episodes)*

## Roku - Official Remote Control (7 prompts)

- install app "Roku - Official Remote Control" *(67 episodes)*
- open app "Roku - Official Remote Control" *(65 episodes)*
- uninstall "Roku - Official Remote Control" *(58 episodes)*
- open app "Roku - Official Remote Control" (install if not already installed) *(55 episodes)*
- open app "Roku - Official Remote Control" (install if not already installed), go to login, and select forgot password *(27 episodes)*
- open app "Roku - Official Remote Control" (install if not already installed) and go to login screen *(21 episodes)*
- open app "Roku - Official Remote Control" (install if not already installed) and enter user name: "autumnal@gmail.com" and password: "stuffing" *(20 episodes)*

## Skype (7 prompts)

- open app "Skype" *(78 episodes)*
- install app "Skype" *(72 episodes)*
- open app "Skype" (install if not already installed) *(71 episodes)*
- uninstall "Skype" *(61 episodes)*
- open app "Skype" (install if not already installed) and enter user name: "rumor@gmail.com" and password: "kinsman" *(19 episodes)*
- open app "Skype" (install if not already installed) and go to login screen *(19 episodes)*
- open app "Skype" (install if not already installed), go to login, and select forgot password *(18 episodes)*

## Speedtest by Ookla (7 prompts)

- open app "Speedtest by Ookla" (install if not already installed) *(78 episodes)*
- open app "Speedtest by Ookla" *(63 episodes)*
- install app "Speedtest by Ookla" *(62 episodes)*
- uninstall "Speedtest by Ookla" *(56 episodes)*
- open app "Speedtest by Ookla" (install if not already installed) and go to login screen *(30 episodes)*
- open app "Speedtest by Ookla" (install if not already installed) and enter user name: "hyena@outlook.com" and password: "terminators" *(18 episodes)*
- open app "Speedtest by Ookla" (install if not already installed), go to login, and select forgot password *(16 episodes)*

## Spotify (7 prompts)

- open app "Spotify" *(71 episodes)*
- uninstall "Spotify" *(60 episodes)*
- open app "Spotify" (install if not already installed) *(58 episodes)*
- install app "Spotify" *(56 episodes)*
- open app "Spotify" (install if not already installed) and go to login screen *(39 episodes)*
- open app "Spotify" (install if not already installed) and enter user name: "infallible@icloud.com" and password: "implored" *(32 episodes)*
- open app "Spotify" (install if not already installed), go to login, and select forgot password *(29 episodes)*

## Spotify: Music and Podcasts (7 prompts)

- install app "Spotify: Music and Podcasts" *(77 episodes)*
- uninstall "Spotify: Music and Podcasts" *(75 episodes)*
- open app "Spotify: Music and Podcasts" (install if not already installed) *(73 episodes)*
- open app "Spotify: Music and Podcasts" *(61 episodes)*
- open app "Spotify: Music and Podcasts" (install if not already installed) and enter user name: "principled@inbox.com" and password: "arrests" *(31 episodes)*
- open app "Spotify: Music and Podcasts" (install if not already installed), go to login, and select forgot password *(27 episodes)*
- open app "Spotify: Music and Podcasts" (install if not already installed) and go to login screen *(21 episodes)*

## TextNow: Call + Text Unlimited (7 prompts)

- install app "TextNow: Call + Text Unlimited" *(66 episodes)*
- open app "TextNow: Call + Text Unlimited" (install if not already installed) *(63 episodes)*
- uninstall "TextNow: Call + Text Unlimited" *(58 episodes)*
- open app "TextNow: Call + Text Unlimited" *(50 episodes)*
- open app "TextNow: Call + Text Unlimited" (install if not already installed) and enter user name: "stoke@yahoo.com" and password: "prompted" *(28 episodes)*
- open app "TextNow: Call + Text Unlimited" (install if not already installed), go to login, and select forgot password *(24 episodes)*
- open app "TextNow: Call + Text Unlimited" (install if not already installed) and go to login screen *(21 episodes)*

## The Home Depot (7 prompts)

- open app "The Home Depot" (install if not already installed) *(73 episodes)*
- install app "The Home Depot" *(69 episodes)*
- open app "The Home Depot" *(67 episodes)*
- uninstall "The Home Depot" *(64 episodes)*
- open app "The Home Depot" (install if not already installed), go to login, and select forgot password *(32 episodes)*
- open app "The Home Depot" (install if not already installed) and go to login screen *(30 episodes)*
- open app "The Home Depot" (install if not already installed) and enter user name: "taproot@icloud.com" and password: "executions" *(24 episodes)*

## Truecaller (7 prompts)

- install app "Truecaller" *(81 episodes)*
- open app "Truecaller" (install if not already installed) *(75 episodes)*
- uninstall "Truecaller" *(69 episodes)*
- open app "Truecaller" *(68 episodes)*
- open app "Truecaller" (install if not already installed) and go to login screen *(24 episodes)*
- open app "Truecaller" (install if not already installed), go to login, and select forgot password *(22 episodes)*
- open app "Truecaller" (install if not already installed) and enter user name: "coauthor@gmail.com" and password: "quadrangle" *(21 episodes)*

## Upside-Cash back on gas & food (7 prompts)

- install app "Upside-Cash back on gas & food" *(79 episodes)*
- uninstall "Upside-Cash back on gas & food" *(72 episodes)*
- open app "Upside-Cash back on gas & food" (install if not already installed) *(63 episodes)*
- open app "Upside-Cash back on gas & food" *(48 episodes)*
- open app "Upside-Cash back on gas & food" (install if not already installed), go to login, and select forgot password *(32 episodes)*
- open app "Upside-Cash back on gas & food" (install if not already installed) and go to login screen *(24 episodes)*
- open app "Upside-Cash back on gas & food" (install if not already installed) and enter user name: "transatlantic@gmail.com" and password: "experiences" *(19 episodes)*

## Venmo (7 prompts)

- open app "Venmo" *(76 episodes)*
- install app "Venmo" *(73 episodes)*
- open app "Venmo" (install if not already installed) *(62 episodes)*
- uninstall "Venmo" *(61 episodes)*
- open app "Venmo" (install if not already installed), go to login, and select forgot password *(35 episodes)*
- open app "Venmo" (install if not already installed) and go to login screen *(27 episodes)*
- open app "Venmo" (install if not already installed) and enter user name: "bleedings@gmail.com" and password: "copied" *(25 episodes)*

## Viber Messenger (7 prompts)

- open app "Viber Messenger" (install if not already installed) *(66 episodes)*
- open app "Viber Messenger" *(64 episodes)*
- uninstall "Viber Messenger" *(64 episodes)*
- install app "Viber Messenger" *(58 episodes)*
- open app "Viber Messenger" (install if not already installed), go to login, and select forgot password *(28 episodes)*
- open app "Viber Messenger" (install if not already installed) and enter user name: "blameless@icloud.com" and password: "Yoknapatawpha" *(24 episodes)*
- open app "Viber Messenger" (install if not already installed) and go to login screen *(23 episodes)*

## VLC for Android (7 prompts)

- open app "VLC for Android" *(76 episodes)*
- open app "VLC for Android" (install if not already installed) *(76 episodes)*
- install app "VLC for Android" *(65 episodes)*
- uninstall "VLC for Android" *(60 episodes)*
- open app "VLC for Android" (install if not already installed) and enter user name: "Yves@outlook.com" and password: "internally" *(27 episodes)*
- open app "VLC for Android" (install if not already installed), go to login, and select forgot password *(20 episodes)*
- open app "VLC for Android" (install if not already installed) and go to login screen *(16 episodes)*

## Walmart Shopping & Grocery (7 prompts)

- open app "Walmart Shopping & Grocery" (install if not already installed) *(63 episodes)*
- open app "Walmart Shopping & Grocery" *(59 episodes)*
- uninstall "Walmart Shopping & Grocery" *(58 episodes)*
- install app "Walmart Shopping & Grocery" *(51 episodes)*
- open app "Walmart Shopping & Grocery" (install if not already installed) and enter user name: "Hans@icloud.com" and password: "executing" *(33 episodes)*
- open app "Walmart Shopping & Grocery" (install if not already installed) and go to login screen *(27 episodes)*
- open app "Walmart Shopping & Grocery" (install if not already installed), go to login, and select forgot password *(22 episodes)*

## WhatsApp Messenger (7 prompts)

- install app "WhatsApp Messenger" *(79 episodes)*
- open app "WhatsApp Messenger" (install if not already installed) *(79 episodes)*
- uninstall "WhatsApp Messenger" *(79 episodes)*
- open app "WhatsApp Messenger" *(53 episodes)*
- open app "WhatsApp Messenger" (install if not already installed), go to login, and select forgot password *(32 episodes)*
- open app "WhatsApp Messenger" (install if not already installed) and enter user name: "cartons@outlook.com" and password: "approximated" *(28 episodes)*
- open app "WhatsApp Messenger" (install if not already installed) and go to login screen *(27 episodes)*

## Yahoo Mail (7 prompts)

- open app "Yahoo Mail" *(76 episodes)*
- install app "Yahoo Mail" *(72 episodes)*
- open app "Yahoo Mail" (install if not already installed) *(69 episodes)*
- uninstall "Yahoo Mail" *(69 episodes)*
- open app "Yahoo Mail" (install if not already installed) and go to login screen *(35 episodes)*
- open app "Yahoo Mail" (install if not already installed) and enter user name: "lawsuit@inbox.com" and password: "pooch" *(20 episodes)*
- open app "Yahoo Mail" (install if not already installed), go to login, and select forgot password *(18 episodes)*

## YouTube Kids (7 prompts)

- install app "YouTube Kids" *(81 episodes)*
- open app "YouTube Kids" *(73 episodes)*
- open app "YouTube Kids" (install if not already installed) *(71 episodes)*
- uninstall "YouTube Kids" *(54 episodes)*
- open app "YouTube Kids" (install if not already installed), go to login, and select forgot password *(25 episodes)*
- open app "YouTube Kids" (install if not already installed) and go to login screen *(24 episodes)*
- open app "YouTube Kids" (install if not already installed) and enter user name: "atmospheric@gmail.com" and password: "raze" *(23 episodes)*

## ZOOM Cloud Meetings (7 prompts)

- install app "ZOOM Cloud Meetings" *(63 episodes)*
- open app "ZOOM Cloud Meetings" (install if not already installed) *(63 episodes)*
- open app "ZOOM Cloud Meetings" *(58 episodes)*
- uninstall "ZOOM Cloud Meetings" *(44 episodes)*
- open app "ZOOM Cloud Meetings" (install if not already installed) and enter user name: "bauxite@icloud.com" and password: "dim" *(28 episodes)*
- open app "ZOOM Cloud Meetings" (install if not already installed), go to login, and select forgot password *(27 episodes)*
- open app "ZOOM Cloud Meetings" (install if not already installed) and go to login screen *(19 episodes)*

## Contacts (6 prompts)

- uninstall "Contacts" *(55 episodes)*
- install app "Contacts" *(44 episodes)*
- open app "Contacts" *(44 episodes)*
- open app "Contacts" (install if not already installed) *(44 episodes)*
- Open my contact list *(3 episodes)*
- add a contact *(1 episode)*

## Calculator (4 prompts)

- uninstall "Calculator" *(50 episodes)*
- open app "Calculator" *(46 episodes)*
- install app "Calculator" *(45 episodes)*
- open app "Calculator" (install if not already installed) *(39 episodes)*

## File Manager (4 prompts)

- open app "File Manager" *(56 episodes)*
- uninstall "File Manager" *(49 episodes)*
- install app "File Manager" *(47 episodes)*
- open app "File Manager" (install if not already installed) *(43 episodes)*

## Google Chat (4 prompts)

- open app "Google Chat" (install if not already installed) *(49 episodes)*
- uninstall "Google Chat" *(45 episodes)*
- install app "Google Chat" *(40 episodes)*
- open app "Google Chat" *(36 episodes)*

## Google Docs (4 prompts)

- open app "Google Docs" *(52 episodes)*
- open app "Google Docs" (install if not already installed) *(48 episodes)*
- install app "Google Docs" *(42 episodes)*
- uninstall "Google Docs" *(42 episodes)*

## Google Drive (4 prompts)

- install app "Google Drive" *(47 episodes)*
- open app "Google Drive" (install if not already installed) *(44 episodes)*
- open app "Google Drive" *(36 episodes)*
- uninstall "Google Drive" *(29 episodes)*

## Google Duo (4 prompts)

- uninstall "Google Duo" *(50 episodes)*
- install app "Google Duo" *(46 episodes)*
- open app "Google Duo" *(46 episodes)*
- open app "Google Duo" (install if not already installed) *(46 episodes)*

## Google Find My Device (4 prompts)

- install app "Google Find My Device" *(55 episodes)*
- uninstall "Google Find My Device" *(54 episodes)*
- open app "Google Find My Device" (install if not already installed) *(51 episodes)*
- open app "Google Find My Device" *(43 episodes)*

## Google Home (4 prompts)

- install app "Google Home" *(56 episodes)*
- uninstall "Google Home" *(54 episodes)*
- open app "Google Home" (install if not already installed) *(47 episodes)*
- open app "Google Home" *(32 episodes)*

## Google Keep (4 prompts)

- uninstall "Google Keep" *(53 episodes)*
- open app "Google Keep" *(52 episodes)*
- open app "Google Keep" (install if not already installed) *(51 episodes)*
- install app "Google Keep" *(45 episodes)*

## Google News (4 prompts)

- install app "Google News" *(55 episodes)*
- uninstall "Google News" *(53 episodes)*
- open app "Google News" *(37 episodes)*
- open app "Google News" (install if not already installed) *(35 episodes)*

## Google Pay: Save, Pay, Manage (4 prompts)

- uninstall "Google Pay: Save, Pay, Manage" *(53 episodes)*
- open app "Google Pay: Save, Pay, Manage" (install if not already installed) *(43 episodes)*
- open app "Google Pay: Save, Pay, Manage" *(41 episodes)*
- install app "Google Pay: Save, Pay, Manage" *(35 episodes)*

## Google Play Games (4 prompts)

- install app "Google Play Games" *(47 episodes)*
- uninstall "Google Play Games" *(47 episodes)*
- open app "Google Play Games" (install if not already installed) *(45 episodes)*
- open app "Google Play Games" *(40 episodes)*

## Google Play Music (4 prompts)

- open app "Google Play Music" *(55 episodes)*
- open app "Google Play Music" (install if not already installed) *(46 episodes)*
- uninstall "Google Play Music" *(46 episodes)*
- install app "Google Play Music" *(42 episodes)*

## Google Play Services (4 prompts)

- install app "Google Play services" *(45 episodes)*
- open app "Google Play services" *(42 episodes)*
- open app "Google Play services" (install if not already installed) *(38 episodes)*
- uninstall "Google Play services" *(38 episodes)*

## Google Sheets (4 prompts)

- open app "Google Sheets" *(51 episodes)*
- install app "Google Sheets" *(43 episodes)*
- uninstall "Google Sheets" *(43 episodes)*
- open app "Google Sheets" (install if not already installed) *(40 episodes)*

## Google Translate (4 prompts)

- open app "Google Translate" (install if not already installed) *(53 episodes)*
- install app "Google Translate" *(50 episodes)*
- uninstall "Google Translate" *(39 episodes)*
- open app "Google Translate" *(38 episodes)*

## Keyboard (Gboard) (4 prompts)

- uninstall "Gboard" *(39 episodes)*
- open app "Gboard" *(36 episodes)*
- install app "Gboard" *(31 episodes)*
- open app "Gboard" (install if not already installed) *(28 episodes)*

## Play Store (2 prompts)

- Show me popular games on the Play Store *(1 episode)*
- Show me productivity apps on the Play Store *(1 episode)*

## Phone (1 prompt)

- Open the phone app and click the voicemail tab. *(2 episodes)*

## YouTube (1 prompt)

- Open Youtube and go to the subscriptions tab *(2 episodes)*

# General — 134 prompts across 16 apps

Miscellaneous app tasks: question-answering via apps, third-party apps and system apps.

## Play Store (38 prompts)

- Check the settings for the Instagram app *(24 episodes)*
- Check the settings for the Twitter app *(23 episodes)*
- Check the settings for the Pandora app *(21 episodes)*
- Check the settings for the Amazon Music app *(20 episodes)*
- Install the eBay app *(20 episodes)*
- Install the Facebook app *(19 episodes)*
- Install the Yahoo app *(19 episodes)*
- Check the settings for the Google Play Music app *(18 episodes)*
- Install the Twitter app *(18 episodes)*
- Check the settings for the Amazon Prime Video app *(17 episodes)*
- Install the Instagram app *(17 episodes)*
- Install the Lyft app *(17 episodes)*
- Check the settings for the Google Maps app *(16 episodes)*
- Check the settings for the Google Play Books app *(16 episodes)*
- Install the Reddit app *(16 episodes)*
- Install the Yelp app *(16 episodes)*
- Open the Google play store app *(16 episodes)*
- Check the settings for the Lyft app *(15 episodes)*
- Check the settings for the Spotify app *(15 episodes)*
- Check the settings for the Amazon Alexa app *(14 episodes)*
- Checkthe settings for the Amazon Prime Music app *(14 episodes)*
- Install the ESPN app *(14 episodes)*
- Install the Wikipedia app *(14 episodes)*
- Check the settings for the Facebook app *(13 episodes)*
- Install the CNN app *(13 episodes)*
- Install the Google app *(13 episodes)*
- Install the Uber app *(13 episodes)*
- Check the settings for the Netflix app *(12 episodes)*
- Install the Pandora app *(12 episodes)*
- Install the Weather app *(12 episodes)*
- Check the settings for the Google Play Store app *(11 episodes)*
- Install the News app *(11 episodes)*
- Install the Spotify app *(11 episodes)*
- Open the play store *(11 episodes)*
- Check the settings for the Amazon Shopping app *(10 episodes)*
- Install the Amazon app *(10 episodes)*
- Install the Starbucks app *(10 episodes)*
- Check the settings for the Uber app *(8 episodes)*

## Chrome (19 prompts)

- Open a new Chrome window *(31 episodes)*
- Open a new Chrome incognito tab *(27 episodes)*
- Check the settings for the Google Chrome app *(23 episodes)*
- Open a new Chrome incognito window *(23 episodes)*
- Open a new Chrome private window *(20 episodes)*
- Open a new window in Chrome *(20 episodes)*
- Open a new incognito tab in the chrome app *(19 episodes)*
- Open a new incognito window in Chrome *(19 episodes)*
- Open a new window in the chrome app *(19 episodes)*
- Open a new Chrome private tab *(18 episodes)*
- Open a new private tab in Chrome *(18 episodes)*
- What time is it? *(18 episodes)*
- Open a new incognito window in the chrome app *(16 episodes)*
- Open a new private window in Chrome *(16 episodes)*
- Open a new tab in Chrome *(16 episodes)*
- Open a new incognito tab in Chrome *(15 episodes)*
- Open a new Chrome tab *(11 episodes)*
- Open a new private window in the chrome app *(10 episodes)*
- Open a new tab in the chrome app *(10 episodes)*

## Clock (18 prompts)

- Open the clock *(36 episodes)*
- Set an alarm for 7pm *(25 episodes)*
- Set an alarm for 1pm *(23 episodes)*
- Set an alarm for 2pm *(23 episodes)*
- Set an alarm for 7am *(22 episodes)*
- Set an alarm for 11am *(21 episodes)*
- Set an alarm for 12pm *(20 episodes)*
- Set an alarm for 6pm *(19 episodes)*
- Open the clock app *(18 episodes)*
- Set an alarm for 4pm *(18 episodes)*
- Set an alarm for 6am *(18 episodes)*
- Set an alarmfor 5pm *(15 episodes)*
- Set an alarm for 3pm *(14 episodes)*
- Set an alarm for 8am *(14 episodes)*
- Set an alarm for 8pm *(14 episodes)*
- Set an alarm for 9am *(14 episodes)*
- What's the time? *(12 episodes)*
- Set an alarm for 10am *(10 episodes)*

## Google Maps (17 prompts)

- Find coffee shops on Maps *(28 episodes)*
- Find a good burger place on Maps *(19 episodes)*
- Search for the best burger restaurants on Maps *(18 episodes)*
- Search for the best pizza restaurants on Maps *(18 episodes)*
- Search for top rated burger restaurants on Maps *(18 episodes)*
- Search for vegetarian restaurants on Maps *(17 episodes)*
- Search for top rated burger restaurants on Google Maps *(16 episodes)*
- Search for top rated pizza restaurants on Maps *(16 episodes)*
- Search for good Italian restaurants on Maps *(14 episodes)*
- Turn on notifications for the Google Maps app *(14 episodes)*
- Search for 5 star sushi restaurants on Maps *(13 episodes)*
- Search for a good pizza place on Maps *(11 episodes)*
- Search for top rated sushi restaurants on Maps *(11 episodes)*
- Turn off notifications for the Google Maps app *(11 episodes)*
- Search for good pizza restaurants on Maps *(9 episodes)*
- Search for top rated seafood restaurants on Google Maps *(8 episodes)*
- Toggle notifications for the Google Maps app *(7 episodes)*

## YouTube (17 prompts)

- Play the latest video from the Wall Street Journal *(32 episodes)*
- Play the latest video from the BBC *(29 episodes)*
- Play the latest video from the Washington Post *(28 episodes)*
- Play the latest video from the Huffington Post *(27 episodes)*
- Play the new Taylor Swift video on YouTube *(23 episodes)*
- Play some music on YouTube *(18 episodes)*
- Play the new Ed Sheeran video on YouTube *(17 episodes)*
- Play the new Katy Perry video on YouTube *(17 episodes)*
- Play the new Demi Lovato video on YouTube *(16 episodes)*
- Play the new Bruno Mars video on YouTube *(15 episodes)*
- Play the new Justin Bieber video on YouTube *(15 episodes)*
- Play the new Selena Gomez video on YouTube *(15 episodes)*
- Play the new Beyonce video on YouTube *(13 episodes)*
- Play the new Ariana Grande video on YouTube *(12 episodes)*
- Check the settings for the YouTube app *(11 episodes)*
- Play the new Drake video on YouTube *(11 episodes)*
- Play the new Maroon 5 video on YouTube *(9 episodes)*

## Google Calendar (6 prompts)

- Open the calendar app *(18 episodes)*
- Open the calendar *(16 episodes)*
- What's on my calendar for the rest of the week? *(16 episodes)*
- What's on my calendar for the rest of the month? *(14 episodes)*
- Open the calendar and show me this week's events? *(11 episodes)*
- Install the Calendar app *(10 episodes)*

## Gmail (4 prompts)

- Check my email inbox *(23 episodes)*
- Check my gmail *(20 episodes)*
- Check my email *(17 episodes)*
- Check my gmail inbox *(14 episodes)*

## Google Photos (3 prompts)

- Open the gallery *(29 episodes)*
- Check the settings for the Google Photos app *(19 episodes)*
- Toggle notifications for the Google Photos app *(14 episodes)*

## Calculator (2 prompts)

- Open the calculator *(32 episodes)*
- Open the calculator app *(14 episodes)*

## Contacts (2 prompts)

- Open the contacts *(61 episodes)*
- Open the contacts app *(21 episodes)*

## Documents (2 prompts)

- Open the downloads *(41 episodes)*
- Open the files app *(14 episodes)*

## Settings (2 prompts)

- Open the settings *(41 episodes)*
- Show me my notifications *(15 episodes)*

## Camera (1 prompt)

- Open the camera *(41 episodes)*

## Google Play Movies (1 prompt)

- Check the settings for the Google Play Movies app *(24 episodes)*

## Messages (1 prompt)

- Open the SMS app *(8 episodes)*

## Music (1 prompt)

- Open the music app *(17 episodes)*

# Single — 87 prompts across 12 apps

Single-step tasks (hindsight-relabeled). Only app-related steps are listed; browser/website steps are excluded.

## Play Store (26 prompts)

- Install instagram *(2 episodes)*
- Open the Play Store *(2 episodes)*
- Search for Zillow *(2 episodes)*
- Search for instagram *(2 episodes)*
- Go to Apps in the Play Store *(1 episode)*
- Go to Google search bar, and search ebay then go to ebay : electronics, cars, fashion on play store  *(1 episode)*
- Go to the Google play store *(1 episode)*
- Install Airbnb *(1 episode)*
- Install Instagram and open it. *(1 episode)*
- Install and open the zillow app *(1 episode)*
- Install eBay - Shop at the Marketplace app from Google play *(1 episode)*
- Install ebay - shop at the marketplace, and open it then close pop up  *(1 episode)*
- Install the Nike app *(1 episode)*
- Install the Walmart app *(1 episode)*
- Install tiktok *(1 episode)*
- Install zillow *(1 episode)*
- Open First post of searched result name "eBay app" *(1 episode)*
- Open first post of searched result name "eBay:Electronics, Cars,Fashion..." *(1 episode)*
- Open the play store *(1 episode)*
- Search for Instagram *(1 episode)*
- Search for instagram in the play store *(1 episode)*
- Search for zillow *(1 episode)*
- Start installing Zillow App *(1 episode)*
- install the nike app *(1 episode)*
- install the walmart app *(1 episode)*
- start installing Airbnb *(1 episode)*

## Gmail (12 prompts)

- New email *(2 episodes)*
- Open Gmail *(2 episodes)*
- Compose an email to 587584 *(1 episode)*
- Go to gmail inbox *(1 episode)*
- Open email settings *(1 episode)*
- Set the email subject to be 'Hey there!' *(1 episode)*
- Show account settings *(1 episode)*
- Type 'How are you?' as the body of the email *(1 episode)*
- Type Hey there! on the subject *(1 episode)*
- View email drafts *(1 episode)*
- Write an email to dbwrtest2@gmail.com *(1 episode)*
- Write an email to dbwrtest2@gmail.com with the subject Hey! *(1 episode)*

## YouTube (12 prompts)

- Clear youtube watch history *(1 episode)*
- Click photo next to Steven Wilson - Routine *(1 episode)*
- Find steven wilson videos *(1 episode)*
- Go to the YouTube library *(1 episode)*
- Open Steven Wilson YouTube channel *(1 episode)*
- Open YouTube *(1 episode)*
- Open youtube settings *(1 episode)*
- Search for steven wilson in YouTube *(1 episode)*
- Subscribe *(1 episode)*
- Subscribe to the channel *(1 episode)*
- search for steven wilson *(1 episode)*
- subscribe to Steven Wilson on YouTube *(1 episode)*

## System / Launcher (11 prompts)

- Go home *(5 episodes)*
- Show all apps *(3 episodes)*
- Press home *(2 episodes)*
- Close out of the current screen *(1 episode)*
- Display all apps *(1 episode)*
- Go to the home screen *(1 episode)*
- Go to the home screen  *(1 episode)*
- Hit the home button *(1 episode)*
- Open the most recent app *(1 episode)*
- Press home button *(1 episode)*
- Return home *(1 episode)*

## Airbnb (5 prompts)

- Display A-Frames *(1 episode)*
- Go to the national parks tab *(1 episode)*
- Open Airbnb and show listings and national parks *(1 episode)*
- Open the airbnb app *(1 episode)*
- show a frame listings *(1 episode)*

## eBay (5 prompts)

- Go to Open eBay app and then close Exclusive savings notification *(1 episode)*
- Go to search bar in eBay *(1 episode)*
- Go to search bar on ebay, and type macbook pro 15 inch then go to macbook pro 15 inch touch bar  *(1 episode)*
- Open "eBay Electronics, Cars, Fashion..." then go to the search button and clear results from the search bar *(1 episode)*
- search for macbook pro 15 inch touch bar on ebay *(1 episode)*

## Google Maps (4 prompts)

- Find bubble tea near me *(1 episode)*
- Open Google Maps *(1 episode)*
- Search for bubble tea *(1 episode)*
- Search for bubble tea near me *(1 episode)*

## Phone (4 prompts)

- Go to the phone keypad *(1 episode)*
- Make a phone calll *(1 episode)*
- Open the phone app *(1 episode)*
- enter 2,5,8 *(1 episode)*

## Instagram (2 prompts)

- Open Instagram *(1 episode)*
- tap instagram *(1 episode)*

## Messages (2 prompts)

- Go to messages *(1 episode)*
- Open the messages app *(1 episode)*

## Settings (2 prompts)

- Go to settings *(1 episode)*
- Turn on wifi using quick settings *(1 episode)*

## YouTube Music (2 prompts)

- Open YT Music *(1 episode)*
- Open the YT Music app *(1 episode)*
