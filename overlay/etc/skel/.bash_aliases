# In kitty the greeting shows a picture. Other terminals here cannot, and show text art.
if [ "$TERM" = xterm-kitty ]; then alias fastfetch='fastfetch -c ~/.config/fastfetch/kitty.jsonc'; fi
