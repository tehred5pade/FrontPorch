This is my personal project. I used other youtube apps with sponsorblock and they had so many features that i never used. doing this app i learned a lot of little things that can be added and had a lot of fun tweaking things the way i wanted. that being said, i dont care to post this out there as this is mainly for me. i do not speak anything besides english and will not support other languages. youre more than welcome to compile this to fit what you want.

this app has modded newpipe, sponsorblock, and peertube. subscription list loads fast with rss feeds and if a feed gives an error, innertube picks it up all in the background. newpipe extractor handles blocking ads before they can get to the stream and sponsorblock blocks anything else. if an ad gets through, let me know.

sponsorblock will work on downloaded videos. if it doesnt then i forgot something and will try and fix it asap

video streams have an auto recovery for when youtube patches streams. if the auto recovery fails its auto recovery, ill implement a fix hopefully within a day. 

shorts algorithm is about as dumb as it comes. algorithm is based off subscribed channels or channels you have liked. there is a 1-2% chance of a channel hop, meaning if a channel you subscribe to follows someone or is subscribed to a channel, you will get their shorts too. this rule applies to channels youve liked shorts from. so if you want shorts from people, youll need to go to their channel and like a short. this was the only way to keep shorts from showing stupid junk.

i used apple podcast for podcast support. apple has a huge library and they dont block apis yet and downloads are fast.

import your newpipe or youtube takeout. imports only support subscribed channels and playlist. system exports will keep channels, playlists, shorts likes and dislikes, subscribed podcasts, and system settings

app has literally 0 permissions and even has measures to block websites from being able to look at phones storage. i dont think youtube will do that but its like 2 lines of code so its there. downloaded videos are stored on the apps own folder so it doesnt need to request permission for downloads. this helps keep the app secured.

i do not know how to upload to izzy yet. will figure that out eventually. 
