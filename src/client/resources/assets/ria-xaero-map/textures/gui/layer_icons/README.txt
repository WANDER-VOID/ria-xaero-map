RIA Xaero Map - 12x12 layer icon overrides
==========================================

Put your PNG files in this folder with exactly these names:

  map.png              - satellite base map toggle
  minimap.png          - minimap base map toggle
  markers.png          - master marker toggle
  border.png           - world border layer
  tori.png             - 共鸣地标 / torii landmarks
  build.png            - 月建 / monthly builds
  rail.png             - 铁路线路 / rail lines
  station.png          - 车站 / stations
  private_station.png  - 地方私铁车站 / private stations
  dot.png              - 普通标记 / generic markers

Specs:
  - 12 x 12 pixels, PNG with alpha
  - transparent background
  - 1 px line-art, white / light gray foreground
  - red (#C0504D) only for a small semantic accent
  - no anti-aliasing; the game renders them at GUI scale

If a file is missing the mod falls back to its built-in procedural icon.
